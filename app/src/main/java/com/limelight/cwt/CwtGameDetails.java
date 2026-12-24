package com.limelight.cwt;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;

import com.limelight.R;

import java.util.Locale;

/** Texts and dialogs about a single game, opened from its context menu in the app grid. */
public final class CwtGameDetails {
    public interface RatingListener {
        /** @param rating tenths of a star, or CwtGame.NO_RATING to remove it */
        void onRatingChosen(int rating);
    }

    private CwtGameDetails() {}

    public static String describe(Context context, CwtGame game) {
        StringBuilder text = new StringBuilder(context.getString(R.string.cwt_game_details, game.name,
                CwtLibraryFilter.formatSourceName(game.source),
                String.format(Locale.getDefault(), "%.1f", game.playtimeMs / 3600000.0)));
        if (game.rating >= 0) {
            text.append('\n').append(context.getString(R.string.cwt_game_details_rating,
                    formatRating(context, game.rating)));
        }
        if (game.favorite) {
            text.append('\n').append(context.getString(R.string.cwt_game_details_favorite));
        }
        return text.toString();
    }

    /** The caller must dismiss the dialog if the activity is destroyed. */
    public static AlertDialog showRatingDialog(Activity activity, CwtGame game, RatingListener listener) {
        String[] labels = new String[CwtLibraryHelper.RATING_CHOICE_COUNT];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = formatRating(activity, CwtLibraryHelper.choiceToRating(i));
        }
        return new AlertDialog.Builder(activity, R.style.CwtDialog)
                .setTitle(activity.getString(R.string.cwt_rate_title, game.name))
                .setSingleChoiceItems(labels, CwtLibraryHelper.ratingToChoice(game.rating), (dialog, which) -> {
                    dialog.dismiss();
                    int rating = CwtLibraryHelper.choiceToRating(which);
                    if (rating != game.rating) {
                        listener.onRatingChosen(rating);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static String formatRating(Context context, int rating) {
        return rating < 0 ? context.getString(R.string.cwt_filter_rating_unrated) :
                context.getString(R.string.cwt_rating_value, rating / 10.0);
    }
}
