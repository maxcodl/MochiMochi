/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 * All rights reserved.
 *
 * This source code is licensed under the BSD-style license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.kawai.mochi;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;

import androidx.annotation.NonNull;

import com.kawai.mochi.BuildConfig;

class WhitelistCheck {
    private static final String AUTHORITY_QUERY_PARAM = "authority";
    private static final String IDENTIFIER_QUERY_PARAM = "identifier";
    private static final String STICKER_APP_AUTHORITY = BuildConfig.CONTENT_PROVIDER_AUTHORITY;
    static final String CONSUMER_WHATSAPP_PACKAGE_NAME = "com.whatsapp";
    static final String SMB_WHATSAPP_PACKAGE_NAME = "com.whatsapp.w4b";
    private static final String CONTENT_PROVIDER = ".provider.sticker_whitelist_check";
    private static final String QUERY_PATH = "is_whitelisted";
    private static final String QUERY_RESULT_COLUMN_NAME = "result";

    private static volatile long installedCheckedAt = -100_000;
    private static volatile boolean cachedConsumerInstalled, cachedSmbInstalled;

    static boolean isWhitelisted(@NonNull Context context, @NonNull String identifier) {
        return isWhitelisted(context, identifier, true);
    }

    /** @param mayBeChunked false skips the chunk-0 fallback queries (pack too small to have been split). */
    static boolean isWhitelisted(@NonNull Context context, @NonNull String identifier, boolean mayBeChunked) {
        try {
            // Up to 8 PackageManager IPCs per call; cache briefly since a list load checks every pack.
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - installedCheckedAt > 10_000) {
                cachedConsumerInstalled = isWhatsAppConsumerAppInstalled(context.getPackageManager());
                cachedSmbInstalled = isWhatsAppSmbAppInstalled(context.getPackageManager());
                installedCheckedAt = now;
            }
            boolean consumerInstalled = cachedConsumerInstalled;
            boolean smbInstalled = cachedSmbInstalled;

            if (!consumerInstalled && !smbInstalled) {
                return false;
            }

            boolean consumerResult = consumerInstalled && isStickerPackWhitelistedInWhatsAppConsumer(context, identifier);
            boolean smbResult = smbInstalled && isStickerPackWhitelistedInWhatsAppSmb(context, identifier);

            if (consumerResult || smbResult) {
                return true;
            }
            if (!mayBeChunked) return false;

            // Fallback for chunked packs: check if the first chunk is whitelisted in WhatsApp
            String chunk0Identifier = identifier + StickerPackChunkManager.CHUNK_SUFFIX + "0";
            boolean consumerChunkResult = consumerInstalled && isStickerPackWhitelistedInWhatsAppConsumer(context, chunk0Identifier);
            boolean smbChunkResult = smbInstalled && isStickerPackWhitelistedInWhatsAppSmb(context, chunk0Identifier);

            return consumerChunkResult || smbChunkResult;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isWhitelistedFromProvider(@NonNull Context context, @NonNull String identifier, String whatsappPackageName) {
        try {
            final String whatsappProviderAuthority = whatsappPackageName + CONTENT_PROVIDER;
            final Uri queryUri = new Uri.Builder()
                    .scheme(ContentResolver.SCHEME_CONTENT)
                    .authority(whatsappProviderAuthority)
                    .appendPath(QUERY_PATH)
                    .appendQueryParameter(AUTHORITY_QUERY_PARAM, STICKER_APP_AUTHORITY)
                    .appendQueryParameter(IDENTIFIER_QUERY_PARAM, identifier)
                    .build();
            try (final Cursor cursor = context.getContentResolver().query(queryUri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    final int whiteListResult = cursor.getInt(cursor.getColumnIndexOrThrow(QUERY_RESULT_COLUMN_NAME));
                    return whiteListResult == 1;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    static boolean isPackageInstalled(String packageName, PackageManager packageManager) {
        if (packageName == null || packageManager == null) return false;
        try {
            android.content.pm.PackageInfo packageInfo = packageManager.getPackageInfo(packageName, 0);
            if (packageInfo != null && packageInfo.applicationInfo != null && packageInfo.applicationInfo.enabled) {
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            final ApplicationInfo applicationInfo = packageManager.getApplicationInfo(packageName, 0);
            if (applicationInfo != null && applicationInfo.enabled) {
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            if (packageManager.getLaunchIntentForPackage(packageName) != null) {
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            android.content.Intent intent = new android.content.Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK");
            intent.setPackage(packageName);
            java.util.List<android.content.pm.ResolveInfo> list = packageManager.queryIntentActivities(intent, 0);
            return list != null && !list.isEmpty();
        } catch (Exception ignored) {
        }
        return false;
    }

    static boolean isWhatsAppConsumerAppInstalled(PackageManager packageManager) {
        return WhitelistCheck.isPackageInstalled(CONSUMER_WHATSAPP_PACKAGE_NAME, packageManager);
    }

    static boolean isWhatsAppSmbAppInstalled(PackageManager packageManager) {
        return WhitelistCheck.isPackageInstalled(SMB_WHATSAPP_PACKAGE_NAME, packageManager);
    }

    static boolean isStickerPackWhitelistedInWhatsAppConsumer(@NonNull Context context, @NonNull String identifier) {
        return isWhitelistedFromProvider(context, identifier, CONSUMER_WHATSAPP_PACKAGE_NAME);
    }

    static boolean isStickerPackWhitelistedInWhatsAppSmb(@NonNull Context context, @NonNull String identifier) {
        return isWhitelistedFromProvider(context, identifier, SMB_WHATSAPP_PACKAGE_NAME);
    }
}
