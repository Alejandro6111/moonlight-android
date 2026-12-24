package com.limelight.cwt;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.widget.ImageView;
import android.widget.TextView;

import com.limelight.LimeLog;
import com.limelight.R;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Loads the covers of Centro Windows Total from memory, disk or the PC, looking like the box art
 * loaded by CachedAppAssetLoader. All methods must be called on the main thread.
 */
public final class CwtCoverLoader {
    private static final int MEMORY_CACHE_KB = 12 * 1024;
    private static final int MAX_PENDING_LOADS = 60;
    // Same validity announced by the PC. An older cover is still shown while it's refreshed.
    private static final long DISK_CACHE_FRESH_MS = 24 * 60 * 60 * 1000L;

    /** Load of a cover into a view. It's the tag of the view until the view is used for something else. */
    private static final class Request {
        final long gameId;
        final WeakReference<ImageView> imageView;
        final WeakReference<TextView> textView;
        volatile boolean detached;
        boolean coverShown;

        Request(long gameId, ImageView imageView, TextView textView) {
            this.gameId = gameId;
            this.imageView = new WeakReference<>(imageView);
            this.textView = new WeakReference<>(textView);
        }

        boolean isAlive() {
            return !detached && imageView.get() != null && textView.get() != null;
        }
    }

    private final CwtLinkClient client;
    private final File directory;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // Separate, so that an unreachable PC doesn't delay the covers that are already on disk
    private final ThreadPoolExecutor diskExecutor = createExecutor(1);
    private final ThreadPoolExecutor networkExecutor = createExecutor(2);
    private final Set<Request> pendingRequests = new HashSet<>();
    private final LruCache<Long, Bitmap> memoryCache = new LruCache<Long, Bitmap>(MEMORY_CACHE_KB) {
        @Override
        protected int sizeOf(Long gameId, Bitmap bitmap) {
            return bitmap.getByteCount() / 1024;
        }
    };

    CwtCoverLoader(Context context, CwtLinkClient client, String linkKey) {
        this.client = client;
        this.directory = new File(context.getCacheDir(), "cwt_covers/" + linkKey);
    }

    private static ThreadPoolExecutor createExecutor(int threads) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(threads, threads, 10, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(MAX_PENDING_LOADS), runnable -> {
                    Thread thread = new Thread(runnable, "CWT covers");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.DiscardOldestPolicy());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public void populateImageView(CwtGame game, ImageView imageView, TextView textView) {
        textView.setText(game.name);

        Object tag = imageView.getTag();
        if (game.hasCover && tag instanceof Request && ((Request) tag).gameId == game.id &&
                pendingRequests.contains(tag)) {
            // It's already loading what we want
            return;
        }
        detach(imageView);
        // Ending a fade out from the previous use of this view sets its image, so do it before setting ours
        imageView.clearAnimation();

        if (!game.hasCover) {
            imageView.setImageResource(R.drawable.no_app_image);
            imageView.setVisibility(View.VISIBLE);
            textView.setVisibility(View.VISIBLE);
            return;
        }

        Bitmap bitmap = memoryCache.get(game.id);
        if (bitmap != null) {
            imageView.setImageBitmap(bitmap);
            imageView.setVisibility(View.VISIBLE);
            textView.setVisibility(View.GONE);
            return;
        }

        imageView.setImageDrawable(null);
        imageView.setVisibility(View.INVISIBLE);
        textView.setVisibility(View.INVISIBLE);

        Request request = new Request(game.id, imageView, textView);
        imageView.setTag(request);
        pendingRequests.add(request);
        diskExecutor.execute(() -> loadFromDisk(request));
    }

    /** Must be called before using a view for anything other than a cover. */
    public void detach(ImageView imageView) {
        Object tag = imageView.getTag();
        if (tag instanceof Request) {
            ((Request) tag).detached = true;
            pendingRequests.remove(tag);
            imageView.setTag(null);
        }
    }

    /** Drops queued loads and the memory cache. Covers still on screen are loaded by resume(). */
    public void cancel() {
        diskExecutor.getQueue().clear();
        networkExecutor.getQueue().clear();
        memoryCache.evictAll();
    }

    void resume() {
        for (Request request : new ArrayList<>(pendingRequests)) {
            if (request.isAlive()) {
                diskExecutor.execute(() -> loadFromDisk(request));
            }
            else {
                pendingRequests.remove(request);
            }
        }
    }

    void destroy() {
        handler.removeCallbacksAndMessages(null);
        diskExecutor.shutdownNow();
        networkExecutor.shutdownNow();
        pendingRequests.clear();
        memoryCache.evictAll();
    }

    // ---- Background threads ----

    private File getFile(long gameId) {
        return new File(directory, gameId + ".jpg");
    }

    private void loadFromDisk(Request request) {
        if (!request.isAlive()) {
            return;
        }

        File file = getFile(request.gameId);
        Bitmap bitmap = file.exists() ? BitmapFactory.decodeFile(file.getPath()) : null;
        long age = System.currentTimeMillis() - file.lastModified();
        boolean fresh = bitmap != null && age >= 0 && age < DISK_CACHE_FRESH_MS;

        if (bitmap != null) {
            memoryCache.put(request.gameId, bitmap);
            handler.post(() -> showCover(request, bitmap));
        }
        else {
            handler.post(() -> showPlaceholder(request));
        }

        if (fresh) {
            handler.post(() -> pendingRequests.remove(request));
        }
        else {
            networkExecutor.execute(() -> loadFromPc(request));
        }
    }

    private void loadFromPc(Request request) {
        if (!request.isAlive()) {
            return;
        }

        Bitmap bitmap = null;
        try {
            byte[] jpeg = client.fetchCoverBytes(request.gameId);
            if (jpeg != null) {
                bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            }
            if (bitmap != null) {
                memoryCache.put(request.gameId, bitmap);
                writeToDisk(request.gameId, jpeg);
            }
        } catch (IOException e) {
            LimeLog.warning("Unable to load CWT cover " + request.gameId + ": " + e);
        }

        final Bitmap finalBitmap = bitmap;
        handler.post(() -> {
            pendingRequests.remove(request);
            if (finalBitmap != null) {
                showCover(request, finalBitmap);
            }
        });
    }

    private void writeToDisk(long gameId, byte[] jpeg) throws IOException {
        directory.mkdirs();
        // Two threads may be writing the same cover, and nobody must read it half-written
        File temporary = File.createTempFile("cover", null, directory);
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(jpeg);
            }
            if (!temporary.renameTo(getFile(gameId))) {
                throw new IOException("Unable to rename the cover");
            }
        } finally {
            temporary.delete();
        }
    }

    // ---- Views ----

    private static void fadeIn(ImageView imageView) {
        imageView.startAnimation(AnimationUtils.loadAnimation(imageView.getContext(), R.anim.boxart_fadein));
        imageView.setVisibility(View.VISIBLE);
    }

    private static void showPlaceholder(Request request) {
        ImageView imageView = request.imageView.get();
        TextView textView = request.textView.get();
        if (request.detached || imageView == null || textView == null || request.coverShown) {
            return;
        }
        imageView.setImageResource(R.drawable.no_app_image);
        fadeIn(imageView);
        textView.setVisibility(View.VISIBLE);
    }

    private static void showCover(Request request, Bitmap bitmap) {
        ImageView imageView = request.imageView.get();
        TextView textView = request.textView.get();
        if (request.detached || imageView == null || textView == null) {
            return;
        }

        textView.setVisibility(View.GONE);
        if (request.coverShown) {
            // Refreshed
            imageView.clearAnimation();
            imageView.setImageBitmap(bitmap);
        }
        else if (imageView.getVisibility() == View.VISIBLE) {
            // Fade out the placeholder first
            Animation fadeOut = AnimationUtils.loadAnimation(imageView.getContext(), R.anim.boxart_fadeout);
            fadeOut.setAnimationListener(new Animation.AnimationListener() {
                @Override
                public void onAnimationStart(Animation animation) {}

                @Override
                public void onAnimationEnd(Animation animation) {
                    if (!request.detached) {
                        imageView.setImageBitmap(bitmap);
                        fadeIn(imageView);
                    }
                }

                @Override
                public void onAnimationRepeat(Animation animation) {}
            });
            imageView.startAnimation(fadeOut);
        }
        else {
            imageView.setImageBitmap(bitmap);
            fadeIn(imageView);
        }
        request.coverShown = true;
    }
}
