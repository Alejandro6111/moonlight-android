package com.limelight.cwt;

import android.content.Context;

import com.limelight.R;

/** User-visible explanations for errors from the link with Centro Windows Total. */
final class CwtTexts {
    private CwtTexts() {}

    static String describe(Context context, CwtPairUri.Error error) {
        switch (error) {
            case UNSUPPORTED_VERSION:
                return context.getString(R.string.cwt_error_version);
            case INVALID_ADDRESS:
                return context.getString(R.string.cwt_error_address);
            case EXPIRED:
                return context.getString(R.string.cwt_error_expired);
            case NOT_A_PAIR_CODE:
                return context.getString(R.string.cwt_error_not_a_code);
            default:
                return context.getString(R.string.cwt_error_incomplete_code);
        }
    }

    static String describe(Context context, String code, String message) {
        switch (code) {
            case "forbidden":
                return context.getString(R.string.cwt_error_forbidden);
            case "unauthorized":
            case "revoked":
                return context.getString(R.string.cwt_error_revoked);
            case "lan_only":
                return context.getString(R.string.cwt_error_lan_only);
            case "agent_unavailable":
                return context.getString(R.string.cwt_error_agent);
            case "contract_mismatch":
                return context.getString(R.string.cwt_error_version);
            case "pairing_closed":
            case "pairing_invalid":
            case CwtLinkClient.ERROR_EXPIRED:
                return context.getString(R.string.cwt_error_expired);
            case CwtLinkClient.ERROR_REJECTED:
                return context.getString(R.string.cwt_error_rejected);
            case CwtLinkClient.ERROR_FINGERPRINT_MISMATCH:
                return context.getString(R.string.cwt_error_fingerprint);
            case CwtLinkClient.ERROR_NO_RESPONSE:
                return context.getString(R.string.cwt_error_no_response);
            default:
                return message == null || message.isEmpty() ?
                        context.getString(R.string.cwt_error_generic, code) : message;
        }
    }
}
