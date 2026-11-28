package com.kawai.mochi;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;
import android.content.res.AssetManager;

import androidx.documentfile.provider.DocumentFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class WastickerParser {
    private static final String TAG = "WastickerParser";
    private static final String PREFS_NAME = "mochi_prefs";
    private static final String KEY_STICKER_FOLDER = "sticker_folder_path";
    private static final String KEY_BUNDLED_SEEDED_PATH = "bundled_seeded_path";
    private static final String KEY_ANIMATED_FLAGS_FIXED = "animated_flags_fixed";
    private static final String CONTENTS_FILE_NAME = "contents.json";

    // ------------------------------------------------------------------------
    //  First‑run seed (bundled packs)
    // ------------------------------------------------------------------------

    public static synchronized void seedBundledPacksIfNeeded(Context context) {
        try {
            String rootPath = getStickerFolderPath(context);
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String seededPath = prefs.getString(KEY_BUNDLED_SEEDED_PATH, null);

            if (rootPath.equals(seededPath)) {
                return;
            }

            if (isCustomPathUri(context)) {
                seedBundledToSafIfNeeded(context, rootPath);
            } else {
                seedBundledToInternalIfNeeded(context, rootPath);
            }
            prefs.edit().putString(KEY_BUNDLED_SEEDED_PATH, rootPath).apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to seed bundled packs", e);
        }
    }

    private static void seedBundledToInternalIfNeeded(Context context, String rootPath) throws IOException, IllegalStateException {
        File rootDir = new File(rootPath);
        if (!rootDir.exists()) {
            rootDir.mkdirs();
        }

        File contentsFile = new File(rootDir, CONTENTS_FILE_NAME);
        if (contentsFile.exists()) {
            return;
        }

        List<StickerPack> bundledPacks;
        try (InputStream is = context.getAssets().open(CONTENTS_FILE_NAME)) {
            bundledPacks = ContentFileParser.parseStickerPacks(is);
        }

        copyAssetFileToInternal(context.getAssets(), CONTENTS_FILE_NAME, contentsFile);

        for (StickerPack pack : bundledPacks) {
            File packDir = new File(rootDir, pack.identifier);
            if (!packDir.exists()) {
                packDir.mkdirs();
            }

            if (pack.trayImageFile != null && !pack.trayImageFile.isEmpty()) {
                copyAssetFileToInternal(context.getAssets(), pack.identifier + "/" + pack.trayImageFile,
                        new File(packDir, pack.trayImageFile));
            }

            if (pack.getStickers() != null) {
                for (Sticker sticker : pack.getStickers()) {
                    if (sticker.imageFileName == null || sticker.imageFileName.isEmpty()) continue;
                    copyAssetFileToInternal(context.getAssets(), pack.identifier + "/" + sticker.imageFileName,
                            new File(packDir, sticker.imageFileName));
                }
            }
        }
    }

    private static void seedBundledToSafIfNeeded(Context context, String rootPath) throws IOException, IllegalStateException {
        DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
        if (root == null) {
            return;
        }

        DocumentFile contentsFile = root.findFile(CONTENTS_FILE_NAME);
        if (contentsFile != null) {
            return;
        }

        List<StickerPack> bundledPacks;
        try (InputStream is = context.getAssets().open(CONTENTS_FILE_NAME)) {
            bundledPacks = ContentFileParser.parseStickerPacks(is);
        }

        DocumentFile createdContents = root.createFile("application/json", CONTENTS_FILE_NAME);
        if (createdContents != null) {
            copyAssetFileToUri(context, CONTENTS_FILE_NAME, createdContents.getUri());
        }

        for (StickerPack pack : bundledPacks) {
            DocumentFile packDir = root.findFile(pack.identifier);
            if (packDir == null) {
                packDir = root.createDirectory(pack.identifier);
            }
            if (packDir == null) {
                continue;
            }

            if (pack.trayImageFile != null && !pack.trayImageFile.isEmpty()) {
                DocumentFile trayFile = packDir.findFile(pack.trayImageFile);
                if (trayFile == null) {
                    trayFile = packDir.createFile("image/*", pack.trayImageFile);
                }
                if (trayFile != null) {
                    copyAssetFileToUri(context, pack.identifier + "/" + pack.trayImageFile, trayFile.getUri());
                }
            }

            if (pack.getStickers() != null) {
                for (Sticker sticker : pack.getStickers()) {
                    if (sticker.imageFileName == null || sticker.imageFileName.isEmpty()) continue;
                    DocumentFile stickerFile = packDir.findFile(sticker.imageFileName);
                    if (stickerFile == null) {
                        stickerFile = packDir.createFile("image/*", sticker.imageFileName);
                    }
                    if (stickerFile != null) {
                        copyAssetFileToUri(context, pack.identifier + "/" + sticker.imageFileName, stickerFile.getUri());
                    }
                }
            }
        }
    }

    private static void copyAssetFileToInternal(AssetManager assetManager, String assetPath, File destFile) throws IOException {
        if (destFile.exists()) {
            return;
        }
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (InputStream is = assetManager.open(assetPath);
             OutputStream os = new FileOutputStream(destFile)) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = is.read(buffer)) > 0) {
                os.write(buffer, 0, len);
            }
        }
    }

    private static void copyAssetFileToUri(Context context, String assetPath, Uri destUri) throws IOException {
        try (InputStream is = context.getAssets().open(assetPath);
             OutputStream os = context.getContentResolver().openOutputStream(destUri, "wt")) {
            if (os == null) {
                throw new IOException("Cannot open output URI: " + destUri);
            }
            byte[] buffer = new byte[8192];
            int len;
            while ((len = is.read(buffer)) > 0) {
                os.write(buffer, 0, len);
            }
        }
    }

    // ------------------------------------------------------------------------
    //  Public progress callback for thumbnail regeneration
    // ------------------------------------------------------------------------

    public interface ProgressCallback {
        void onProgress(int current, int total);
    }

    // ------------------------------------------------------------------------
    //  Thumbnail deletion / regeneration (public)
    // ------------------------------------------------------------------------

    private static void deleteThumbnailsForPack(Context context, String packId) throws IOException {
        String rootPath = getStickerFolderPath(context);
        if (isCustomPathUri(context)) {
            DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            DocumentFile packDir = root != null ? root.findFile(packId) : null;
            if (packDir == null) return;
            // Delete the thumbnails/ subfolder entirely
            DocumentFile thumbDir = packDir.findFile("thumbnails");
            if (thumbDir != null && thumbDir.exists()) {
                thumbDir.delete();
            }
            // Also clean up any legacy flat thumb_ files from older versions
            for (DocumentFile file : packDir.listFiles()) {
                if (file.getName() != null && file.getName().startsWith("thumb_")) {
                    file.delete();
                }
            }
        } else {
            File packDir = new File(new File(rootPath), packId);
            if (!packDir.exists()) return;
            // Delete the thumbnails/ subfolder entirely
            File thumbDir = new File(packDir, "thumbnails");
            if (thumbDir.exists()) deleteRecursive(thumbDir);
            // Also clean up any legacy flat thumb_ files from older versions
            File[] files = packDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.getName().startsWith("thumb_")) f.delete();
                }
            }
        }

        // Clean up the local mirror cache for this pack
        StickerContentProvider.deleteMirrorPack(context, packId);
        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) provider.invalidateSafDirCache();
    }

        /**
     * Regenerates all thumbnails for all packs, showing progress via callback.
     * Deletes any existing thumbnails first.
     */
    public static void regenerateAllThumbnails(Context context, ProgressCallback callback) throws IOException, JSONException {
        JSONObject master = getOrSeedMasterRoot(context);
        JSONArray packs = master.optJSONArray("sticker_packs");
        if (packs == null) return;

        int total = 0;
        for (int i = 0; i < packs.length(); i++) {
            JSONObject pack = packs.getJSONObject(i);
            JSONArray stickers = pack.optJSONArray("stickers");
            if (stickers != null) total += stickers.length();
        }

        int processed = 0;
        for (int i = 0; i < packs.length(); i++) {
            JSONObject pack = packs.getJSONObject(i);
            String identifier = pack.optString("identifier");
            // Delete old thumbnails first
            deleteThumbnailsForPack(context, identifier);

            JSONArray stickers = pack.optJSONArray("stickers");
            if (stickers == null) continue;
            for (int s = 0; s < stickers.length(); s++) {
                String fileName = stickers.getJSONObject(s).optString("image_file");
                if (fileName.isEmpty()) continue;
                try {
                    generateThumbnailForSticker(context, identifier, fileName);
                } catch (Exception e) {
                    Log.w(TAG, "Failed to generate thumbnail for " + identifier + "/" + fileName, e);
                }
                processed++;
                if (callback != null) {
                    callback.onProgress(processed, total);
                }
            }
        }
        // Mark migration as done (so it won't run again on next start)
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putBoolean("thumbnails_generated", true).apply();
    }

    // ------------------------------------------------------------------------
    //  Core thumbnail generator (used by all import/edit paths)
    // ------------------------------------------------------------------------

    /**
     * Generates a WebP thumbnail for a sticker inside its pack's {@code thumbnails/} subfolder.
     * Thumbnail path: {@code <pack_root>/<packId>/thumbnails/thumb_<fileName>}
     * The thumbnail size is determined by StickerProcessor.THUMB_SIZE.
     */
    private static void generateThumbnailForSticker(Context context, String packId, String fileName)
            throws IOException {
        if (fileName == null || fileName.isEmpty()) return;
        String thumbName = "thumb_" + fileName;
        String rootPath = getStickerFolderPath(context);

        if (isCustomPathUri(context)) {
            StickerContentProvider provider = StickerContentProvider.getInstance();
            DocumentFile original;
            DocumentFile thumbDir;
            if (provider != null) {
                // Cache-coherent path: avoids the findFile()/findFile()/createFile()
                // chain (2-3 SAF IPC round-trips per sticker) that made bulk
                // thumbnail generation slow on SD-card-backed folders.
                original = provider.getOrCreateSafFileCached(context, packId, fileName, null);
                if (original == null || !original.exists()) return;
                // Get or create the thumbnails/ subfolder
                thumbDir = provider.getOrCreateSafSubdirCached(context, packId, "thumbnails");
            } else {
                // Fallback: provider not yet created, use direct (uncached) lookups.
                DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
                if (root == null) return;
                DocumentFile packDir = root.findFile(packId);
                if (packDir == null) return;
                original = packDir.findFile(fileName);
                if (original == null || !original.exists()) return;
                thumbDir = packDir.findFile("thumbnails");
                if (thumbDir == null) thumbDir = packDir.createDirectory("thumbnails");
            }
            if (thumbDir == null) return;
            DocumentFile thumb = provider != null
                    ? provider.getOrCreateSafThumbCached(context, packId, thumbDir, thumbName)
                    : thumbDir.findFile(thumbName);
            if (thumb == null) thumb = thumbDir.createFile("image/webp", thumbName);
            if (thumb != null) {
                StickerProcessor.createThumbnail(context, original.getUri(), thumb.getUri());
                // Drop any stale internal-storage mirror so the next read re-mirrors
                // the freshly generated thumbnail instead of serving old bytes.
                File staleMirror = new File(StickerContentProvider.getThumbMirrorDir(context, packId), thumbName);
                if (staleMirror.exists()) staleMirror.delete();
            }
        } else {
            // ─── Internal storage path ──────────────────────────────────────────────
            File packDir = new File(new File(rootPath), packId);
            File original = new File(packDir, fileName);
            if (!original.exists()) return;
            File thumbSubDir = new File(packDir, "thumbnails");
            if (!thumbSubDir.exists()) thumbSubDir.mkdirs();
            File thumb = new File(thumbSubDir, thumbName);
            StickerProcessor.createThumbnail(original, thumb);

            // Also clean up any stale mirror file
            File staleMirror = new File(StickerContentProvider.getThumbMirrorDir(context, packId), thumbName);
            if (staleMirror.exists()) staleMirror.delete();
        }
    }

    /**
     * One‑time migration: generates missing thumbnails for all existing sticker packs.
     * Call this once from StickerApplication.onCreate().
     */
    public static void generateMissingThumbnails(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (prefs.getBoolean("thumbnails_generated", false)) return;

        try {
            JSONObject master = getOrSeedMasterRoot(context);
            JSONArray packs = master.optJSONArray("sticker_packs");
            if (packs == null) return;

            for (int i = 0; i < packs.length(); i++) {
                JSONObject pack = packs.getJSONObject(i);
                String identifier = pack.optString("identifier");
                JSONArray stickers = pack.optJSONArray("stickers");
                if (stickers == null) continue;
                for (int s = 0; s < stickers.length(); s++) {
                    String fileName = stickers.getJSONObject(s).optString("image_file");
                    if (!fileName.isEmpty()) {
                        try {
                            generateThumbnailForSticker(context, identifier, fileName);
                        } catch (Exception e) {
                            Log.w(TAG, "Failed thumbnail for " + identifier + "/" + fileName, e);
                        }
                    }
                }
            }
            prefs.edit().putBoolean("thumbnails_generated", true).apply();
        } catch (Exception e) {
            Log.e(TAG, "Thumbnail migration failed", e);
        }
    }

    /**
     * Helper for parallel thumbnail regeneration used by ThumbnailRegenerationManager.
     */
    public static void regenerateThumbnailsForPackParallel(Context context, String identifier, JSONArray stickers, boolean deleteExisting, Runnable onStickerDone) throws IOException, JSONException {
        if (deleteExisting) {
            deleteThumbnailsForPack(context, identifier);
        }
        if (stickers == null) return;
        for (int s = 0; s < stickers.length(); s++) {
            String fileName = stickers.getJSONObject(s).optString("image_file");
            if (!fileName.isEmpty()) {
                try {
                    generateThumbnailForSticker(context, identifier, fileName);
                } catch (Exception e) {
                    Log.w(TAG, "Failed to generate thumbnail for " + identifier + "/" + fileName, e);
                }
            }
            if (onStickerDone != null) {
                onStickerDone.run();
            }
        }
    }

    // ------------------------------------------------------------------------
    //  Import / Export / Merge (unchanged from your original code)
    //  All these methods now call generateThumbnailForSticker() after copying
    //  a sticker file, so thumbnails are created automatically.
    // ------------------------------------------------------------------------

    public interface ImportProgressCallback {
        void onProgress(int current, int total);
    }

    public static String importStickerPack(Context context, Uri uri) throws IOException, JSONException {
        return importStickerPack(context, uri, null);
    }

    public static String importStickerPack(Context context, Uri uri, ImportProgressCallback callback) throws IOException, JSONException {
        File tempDir = new File(context.getCacheDir(), "wasticker_import_" + System.currentTimeMillis());
        tempDir.mkdirs();

        try {
            InputStream inputStream = context.getContentResolver().openInputStream(uri);
            if (inputStream == null) throw new IOException("Cannot open URI: " + uri);
            unzip(inputStream, tempDir);
            inputStream.close();

            File contentsFile = new File(tempDir, "contents.json");
            JSONArray packsArray = new JSONArray();

            if (contentsFile.exists()) {
                String contentsJson = readStringFromFile(contentsFile);
                JSONObject root = new JSONObject(contentsJson);
                packsArray = root.optJSONArray("sticker_packs");
            } else {
                File titleFile = new File(tempDir, "title.txt");
                if (!titleFile.exists()) throw new IOException("Invalid sticker pack: missing title.txt and contents.json");

                String title = readStringFromFile(titleFile).trim();
                String author = "Bot";
                File authorFile = new File(tempDir, "author.txt");
                if (authorFile.exists()) author = readStringFromFile(authorFile).trim();

                JSONObject botPack = new JSONObject();
                String newId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
                botPack.put("identifier", newId);
                botPack.put("name", title.isEmpty() ? "Imported Pack" : title);
                botPack.put("publisher", author);
                botPack.put("tray_image_file", "tray.png");
                botPack.put("image_data_version", "1");
                botPack.put("stickers", new JSONArray());
                packsArray.put(botPack);
            }

            int totalStickersAllPacks = 0;
            if (packsArray != null) {
                for (int p = 0; p < packsArray.length(); p++) {
                    JSONArray stickers = packsArray.getJSONObject(p).optJSONArray("stickers");
                    if (stickers != null) totalStickersAllPacks += stickers.length();
                }
            }

            int stickersProcessed = 0;
            String firstPackIdentifier = null;
            JSONObject masterRoot = getOrSeedMasterRoot(context);
            JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");

            final boolean isSAF = isCustomPathUri(context);
            final DocumentFile safRoot = isSAF
                    ? DocumentFile.fromTreeUri(context, Uri.parse(getStickerFolderPath(context)))
                    : null;

            if (packsArray != null) {
                for (int p = 0; p < packsArray.length(); p++) {
                    JSONObject packJson = packsArray.getJSONObject(p);
                    String identifier = packJson.optString("identifier", UUID.randomUUID().toString());
                    String tgSetName = packJson.optString("telegram_set_name", "").trim().toLowerCase(java.util.Locale.US);
                    String packName = packJson.optString("name", "").trim();
                    String packPublisher = packJson.optString("publisher", "").trim();

                    int existingIndex = -1;
                    for (int i = 0; i < masterPacks.length(); i++) {
                        JSONObject existing = masterPacks.getJSONObject(i);
                        String existingId = existing.optString("identifier", "");
                        String existingTgName = existing.optString("telegram_set_name", "").trim().toLowerCase(java.util.Locale.US);
                        String existingName = existing.optString("name", "").trim();
                        String existingPub = existing.optString("publisher", "").trim();

                        // 1. Direct identifier match
                        if (!identifier.isEmpty() && identifier.equals(existingId)) {
                            existingIndex = i;
                            break;
                        }
                        // 2. Telegram set name match
                        if (!tgSetName.isEmpty() && !existingTgName.isEmpty() && tgSetName.equals(existingTgName)) {
                            existingIndex = i;
                            identifier = existingId;
                            packJson.put("identifier", identifier);
                            break;
                        }
                        // 3. Name and publisher match (fallback for legacy imports)
                        if (!packName.isEmpty() && !packPublisher.isEmpty()
                                && packName.equalsIgnoreCase(existingName)
                                && packPublisher.equalsIgnoreCase(existingPub)) {
                            existingIndex = i;
                            identifier = existingId;
                            packJson.put("identifier", identifier);
                            break;
                        }
                    }

                    if (firstPackIdentifier == null) firstPackIdentifier = identifier;

                    ensureDirectory(context, identifier, safRoot);
                    DocumentFile packDirDoc = (safRoot != null) ? safRoot.findFile(identifier) : null;

                    String trayImageFile = packJson.optString("tray_image_file", "tray.png");
                    File traySource = new File(tempDir, trayImageFile);
                    if (traySource.exists()) {
                        copyToPackFolder(context, traySource, identifier, trayImageFile, packDirDoc);
                    }

                    boolean detectedAnimated = false;
                    JSONArray stickers = packJson.optJSONArray("stickers");
                    DocumentFile thumbDirDoc = null;
                    Map<String, DocumentFile> thumbIndex = new HashMap<>();
                    if (stickers != null && isSAF) {
                        thumbDirDoc = openThumbDir(context, identifier, packDirDoc);
                        if (thumbDirDoc != null) {
                            for (SafLister.Entry e : SafLister.list(context, thumbDirDoc.getUri())) {
                                thumbIndex.put(e.name, DocumentFile.fromSingleUri(context, e.uri));
                            }
                        }
                    }
                    if (stickers != null) {
                        for (int s = 0; s < stickers.length(); s++) {
                            String imageFile = stickers.getJSONObject(s).optString("image_file", "");
                            File src = new File(tempDir, imageFile);
                            if (src.exists()) {
                                copyToPackFolder(context, src, identifier, imageFile, packDirDoc);

                                // Prefer a thumbnail the bot already generated and shipped
                                // inside the .wasticker zip (thumbnails/thumb_<imageFile>, or
                                // top-level thumb_<imageFile> in older zips) — just copy
                                // it in. Only fall back to generating one on-device (slow:
                                // decode + resize + re-encode, plus extra SAF round-trips)
                                // for packs from an older bot version that didn't include one.
                                String thumbFileName = "thumb_" + imageFile;
                                File thumbSrc = new File(new File(tempDir, "thumbnails"), thumbFileName);
                                if (!thumbSrc.exists()) thumbSrc = new File(tempDir, thumbFileName);
                                if (thumbSrc.exists()) {
                                    try {
                                        copyThumbToPack(context, thumbSrc, identifier, thumbFileName,
                                                thumbDirDoc, thumbIndex);
                                    } catch (IOException e) {
                                        Log.w(TAG, "Failed to copy pre-generated thumbnail for " + imageFile
                                                + ", falling back to on-device generation", e);
                                        try {
                                            generateThumbnailForSticker(context, identifier, imageFile);
                                        } catch (IOException e2) {
                                            Log.w(TAG, "Failed to generate thumbnail for " + imageFile, e2);
                                        }
                                    }
                                } else {
                                    try {
                                        generateThumbnailForSticker(context, identifier, imageFile);
                                    } catch (IOException e) {
                                        Log.w(TAG, "Failed to generate thumbnail for " + imageFile, e);
                                    }
                                }

                                if (!detectedAnimated) {
                                    try {
                                        StickerInfoAdapter.WebPInfo info = StickerInfoAdapter.readWebPInfo(src);
                                        if (info.isAnimated) detectedAnimated = true;
                                    } catch (Exception ignored) {}
                                }
                            }
                            stickersProcessed++;
                            if (callback != null) {
                                callback.onProgress(stickersProcessed, totalStickersAllPacks);
                            }
                        }
                    }

                    if (detectedAnimated) {
                        packJson.put("animated_sticker_pack", true);
                    } else if (!packJson.has("animated_sticker_pack")) {
                        packJson.put("animated_sticker_pack", false);
                    }

                    if (!packJson.has("image_data_version")) {
                        packJson.put("image_data_version", "1");
                    }
                    if (existingIndex >= 0) {
                        masterPacks.put(existingIndex, packJson);
                    } else {
                        masterPacks.put(packJson);
                    }
                }
            }

            saveMasterContents(context, masterRoot);
            StickerContentProvider provider = StickerContentProvider.getInstance();
            if (provider != null) provider.invalidateStickerPackList();
            StickerUpdateManager.triggerUpdate();
            return firstPackIdentifier;

        } finally {
            deleteRecursive(tempDir);
        }
    }

    private static void ensureDirectory(Context context, String packId) throws IOException {
        ensureDirectory(context, packId, null);
    }

    private static void ensureDirectory(Context context, String packId, DocumentFile preloadedRoot) throws IOException {
        String rootPath = getStickerFolderPath(context);
        if (isCustomPathUri(context)) {
            DocumentFile root = preloadedRoot != null ? preloadedRoot
                    : DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            if (root == null) throw new IOException("Cannot access custom folder");
            DocumentFile packDir = root.findFile(packId);
            if (packDir == null) {
                root.createDirectory(packId);
                StickerContentProvider provider = StickerContentProvider.getInstance();
                if (provider != null) provider.invalidateSafDirCache();
            }
        } else {
            File packDir = new File(new File(rootPath), packId);
            if (!packDir.exists()) packDir.mkdirs();
        }
    }

    private static void copyToPackFolder(Context context, File src, String packId, String fileName) throws IOException {
        copyToPackFolder(context, src, packId, fileName, null);
    }

    private static void copyToPackFolder(Context context, File src, String packId, String fileName,
                                         DocumentFile packDirDoc) throws IOException {
        String rootPath = getStickerFolderPath(context);
        if (isCustomPathUri(context)) {
            DocumentFile destFile;
            StickerContentProvider provider = StickerContentProvider.getInstance();
            if (provider != null) {
                // Cache-coherent path: avoids the findFile()/findFile()/createFile()
                // chain (2-3 SAF IPC round-trips per sticker, each one listing every
                // file already in the pack folder) that this same fix already solved
                // for thumbnail generation. This was the missing half of that fix —
                // it made bulk *sticker* import slow on SD-card-backed folders,
                // scaling worse the more stickers were already in the pack.
                destFile = provider.getOrCreateSafFileCached(context, packId, fileName, "image/*");
            } else {
                // Fallback: provider not yet created, use direct (uncached) lookups.
                DocumentFile packDir = packDirDoc;
                if (packDir == null) {
                    DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
                    packDir = root != null ? root.findFile(packId) : null;
                }
                if (packDir == null) throw new IOException("Pack directory not found: " + packId);
                destFile = packDir.findFile(fileName);
                if (destFile == null) destFile = packDir.createFile("image/*", fileName);
            }
            if (destFile == null) throw new IOException("Could not create file: " + fileName);
            copyFileToUri(context, src, destFile.getUri());
        } else {
            File dest = new File(new File(new File(rootPath), packId), fileName);
            copyFile(src, dest);
        }
    }

    /** SAF only: opens the pack's thumbnails/ folder once per import. */
    private static DocumentFile openThumbDir(Context context, String packId, DocumentFile packDirDoc) {
        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) return provider.getOrCreateSafSubdirCached(context, packId, "thumbnails");
        if (packDirDoc == null) return null;
        DocumentFile dir = packDirDoc.findFile("thumbnails");
        return dir != null ? dir : packDirDoc.createDirectory("thumbnails");
    }

    /**
     * Copies a bot-shipped thumbnail into {@code <pack>/thumbnails/}, where
     * StickerContentProvider reads it. On SAF, {@code thumbIndex} is the folder
     * listed once per pack, so no per-sticker findFile() scan.
     */
    private static void copyThumbToPack(Context context, File src, String packId, String thumbName,
                                        DocumentFile thumbDir, Map<String, DocumentFile> thumbIndex)
            throws IOException {
        if (isCustomPathUri(context)) {
            if (thumbDir == null) throw new IOException("thumbnails folder unavailable: " + packId);
            DocumentFile dest = thumbIndex.get(thumbName);
            if (dest == null) {
                dest = thumbDir.createFile("image/webp", thumbName);
                if (dest == null) throw new IOException("Could not create file: " + thumbName);
                thumbIndex.put(thumbName, dest);
            }
            copyFileToUri(context, src, dest.getUri());
        } else {
            File dir = new File(new File(new File(getStickerFolderPath(context)), packId), "thumbnails");
            if (!dir.exists()) dir.mkdirs();
            copyFile(src, new File(dir, thumbName));
        }
        File staleMirror = new File(StickerContentProvider.getThumbMirrorDir(context, packId), thumbName);
        if (staleMirror.exists()) staleMirror.delete();
    }

    private static JSONObject getOrSeedMasterRoot(Context context) throws IOException, JSONException {
        String rootPath = getStickerFolderPath(context);
        String json = null;
        if (isCustomPathUri(context)) {
            DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            DocumentFile contents = root != null ? findSafChildFile(context, root, "contents.json") : null;
            if (contents != null) {
                try (InputStream is = context.getContentResolver().openInputStream(contents.getUri())) {
                    json = readStringFromStream(is);
                }
            }
        } else {
            File masterContentsFile = new File(rootPath, "contents.json");
            if (masterContentsFile.exists()) json = readStringFromFile(masterContentsFile);
        }

        JSONObject masterRoot;
        if (json != null) {
            masterRoot = new JSONObject(json);
            if (sanitizeMasterRoot(masterRoot)) {
                saveMasterContents(context, masterRoot);
            }
            return masterRoot;
        }

        masterRoot = new JSONObject();
        masterRoot.put("sticker_packs", new JSONArray());
        return masterRoot;
    }

    private static boolean sanitizeMasterRoot(JSONObject masterRoot) throws JSONException {
        JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");
        if (masterPacks == null || masterPacks.length() <= 1) return false;

        JSONArray cleanPacks = new JSONArray();
        java.util.Set<String> seenIdentifiers = new java.util.HashSet<>();
        java.util.Set<String> seenTgSetNames = new java.util.HashSet<>();
        boolean modified = false;

        for (int i = 0; i < masterPacks.length(); i++) {
            JSONObject pack = masterPacks.getJSONObject(i);
            String id = pack.optString("identifier", "").trim();
            String tgName = pack.optString("telegram_set_name", "").trim().toLowerCase(java.util.Locale.US);

            boolean isDuplicate = false;
            if (!id.isEmpty() && seenIdentifiers.contains(id)) {
                isDuplicate = true;
            } else if (!tgName.isEmpty() && seenTgSetNames.contains(tgName)) {
                isDuplicate = true;
            }

            if (isDuplicate) {
                modified = true;
                Log.w(TAG, "Sanitizing contents.json: removing duplicate pack identifier=" + id + ", tg_set_name=" + tgName);
            } else {
                if (!id.isEmpty()) seenIdentifiers.add(id);
                if (!tgName.isEmpty()) seenTgSetNames.add(tgName);
                cleanPacks.put(pack);
            }
        }

        if (modified) {
            masterRoot.put("sticker_packs", cleanPacks);
        }
        return modified;
    }

    private static void saveMasterContents(Context context, JSONObject root) throws IOException {
        String rootPath = getStickerFolderPath(context);
        String content;
        // Compact: pretty-printing made the file ~30% bigger to write/read over SAF on every save.
        content = root.toString();
        if (isCustomPathUri(context)) {
            DocumentFile rootDoc = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            if (rootDoc == null) throw new IOException("Root folder inaccessible");
            DocumentFile contents = findSafChildFile(context, rootDoc, "contents.json");
            if (contents == null) contents = rootDoc.createFile("application/json", "contents.json");
            if (contents == null) throw new IOException("Could not create contents.json");
            try (OutputStream os = context.getContentResolver().openOutputStream(contents.getUri(), "wt")) {
                os.write(content.getBytes("UTF-8"));
            }
        } else {
            File masterContentsFile = new File(rootPath, "contents.json");
            writeStringToFile(masterContentsFile, content);
        }
    }

    /** findFile() costs one binder call per child (name lookup); this is one query. */
    static DocumentFile findSafChildFile(Context context, DocumentFile dir, String name) {
        for (SafLister.Entry e : SafLister.list(context, dir.getUri())) {
            if (!e.isDirectory && name.equals(e.name)) return DocumentFile.fromSingleUri(context, e.uri);
        }
        return null;
    }

    public static String getStickerFolderPath(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String storedValue = prefs.getString(KEY_STICKER_FOLDER, null);
        if (storedValue == null || storedValue.isEmpty()) {
            File defaultDir = new File(context.getFilesDir(), "stickers");
            if (!defaultDir.exists()) defaultDir.mkdirs();
            return defaultDir.getAbsolutePath();
        }
        return storedValue;
    }

    public static String getDisplayablePath(Context context, String path) {
        if (path == null) return "Internal Storage";
        if (path.startsWith("content://")) {
            try {
                String decoded = Uri.decode(path);
                int lastColon = decoded.lastIndexOf(':');
                if (lastColon != -1) return decoded.substring(lastColon + 1);
                return Uri.parse(path).getLastPathSegment();
            } catch (Exception e) { return "External Folder"; }
        }
        String internalPrefix = context.getFilesDir().getAbsolutePath();
        if (path.startsWith(internalPrefix)) return "Internal Storage";
        return new File(path).getName();
    }

    public static boolean isCustomPathUri(Context context) {
        String path = getStickerFolderPath(context);
        return path != null && path.startsWith("content://");
    }

    public static void setStickerFolderPath(Context context, String path) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_STICKER_FOLDER, path).apply();
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEY_BUNDLED_SEEDED_PATH).apply();
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEY_ANIMATED_FLAGS_FIXED).apply();
        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) provider.invalidateStickerPackList();
    }

    // ------------------------------------------------------------------------
    //  Utility I/O
    // ------------------------------------------------------------------------

    public static String readStringFromFile(File file) throws IOException {
        try (InputStream is = new FileInputStream(file)) {
            return readStringFromStream(is);
        }
    }

    private static String readStringFromStream(InputStream is) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line).append("\n");
        }
        return sb.toString();
    }

    private static void writeStringToFile(File file, String content) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes("UTF-8"));
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buffer = new byte[8192]; int len;
            while ((len = fis.read(buffer)) > 0) fos.write(buffer, 0, len);
        }
    }

    private static byte[] readPackFileBytes(Context context, String identifier, String fileName, DocumentFile packDirDoc) throws IOException {
        if (fileName == null || fileName.isEmpty()) return null;

        if (isCustomPathUri(context)) {
            DocumentFile packDir = packDirDoc;
            if (packDir == null) {
                DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(getStickerFolderPath(context)));
                packDir = root != null ? root.findFile(identifier) : null;
            }
            if (packDir == null) return null;

            DocumentFile file = packDir.findFile(fileName);
            if (file == null) return null;
            try (InputStream is = context.getContentResolver().openInputStream(file.getUri())) {
                if (is == null) return null;
                return readAllBytes(is);
            }
        }

        File rootFile = new File(new File(getStickerFolderPath(context), identifier), fileName);
        if (!rootFile.exists()) return null;
        try (InputStream is = new FileInputStream(rootFile)) {
            return readAllBytes(is);
        }
    }

    private static byte[] readAllBytes(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int len;
        while ((len = is.read(buffer)) > 0) {
            bos.write(buffer, 0, len);
        }
        return bos.toByteArray();
    }

    private static void putZipEntry(ZipOutputStream zos, String name, byte[] data) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(data);
        zos.closeEntry();
    }

    private static final long MAX_UNCOMPRESSED_BYTES = 200 * 1024 * 1024L; // 200 MB limit
    private static final int MAX_ENTRY_COUNT = 2000; // 2000 files limit

    private static void unzip(InputStream is, File destDir) throws IOException {
        String destCanonicalPath = destDir.getCanonicalPath();
        if (!destCanonicalPath.endsWith(File.separator)) {
            destCanonicalPath += File.separator;
        }

        ZipInputStream zis = new ZipInputStream(is);
        ZipEntry entry;
        long totalBytes = 0;
        int entryCount = 0;

        while ((entry = zis.getNextEntry()) != null) {
            entryCount++;
            if (entryCount > MAX_ENTRY_COUNT) {
                throw new IOException("Invalid or oversized sticker pack file: exceeded maximum entry count (" + MAX_ENTRY_COUNT + ")");
            }

            File file = new File(destDir, entry.getName());
            String fileCanonicalPath = file.getCanonicalPath();

            if (!fileCanonicalPath.startsWith(destCanonicalPath)) {
                throw new IOException("Zip entry attempted path traversal outside target directory: " + entry.getName());
            }

            if (entry.isDirectory()) {
                file.mkdirs();
            } else {
                File parent = file.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(file))) {
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = zis.read(buffer)) > 0) {
                        totalBytes += len;
                        if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                            throw new IOException("Invalid or oversized sticker pack file: exceeded maximum size limit (200MB)");
                        }
                        bos.write(buffer, 0, len);
                    }
                }
            }
            zis.closeEntry();
        }
        zis.close();
    }

    private static void deleteRecursive(File fileOrDir) {
        if (fileOrDir.isDirectory()) {
            File[] children = fileOrDir.listFiles();
            if (children != null) for (File child : children) deleteRecursive(child);
        }
        fileOrDir.delete();
    }

    // ------------------------------------------------------------------------
    //  Public API: delete, export, save, merge, etc.
    // ------------------------------------------------------------------------

    /**
     * Minimum stickers WhatsApp requires in a pack before it can be added.
     * Used to block a delete that would leave the pack in an unaddable state.
     */
    private static final int WA_MIN_STICKERS_PER_PACK = 3;

    /**
     * Deletes a single sticker from a pack: removes its entry from
     * contents.json, deletes the sticker file and its thumbnail, then
     * invalidates the content provider and notifies listeners — mirroring
     * deleteStickerPack()'s pattern so the change takes effect everywhere
     * (list screen, details screen, WhatsApp's own pack validator) without
     * needing an app restart.
     *
     * @throws IllegalStateException if deleting would drop the pack below
     *         WhatsApp's minimum of 3 stickers per pack.
     */
    public static void deleteSticker(Context context, String packIdentifier, String stickerFileName)
            throws IOException, JSONException {
        // 1. Remove the sticker's entry from contents.json
        JSONObject masterRoot = getOrSeedMasterRoot(context);
        JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");
        if (masterPacks == null) return;

        JSONObject targetPack = null;
        int targetPackIndex = -1;
        for (int i = 0; i < masterPacks.length(); i++) {
            JSONObject pack = masterPacks.getJSONObject(i);
            if (pack.optString("identifier").equals(packIdentifier)) {
                targetPack = pack;
                targetPackIndex = i;
                break;
            }
        }
        if (targetPack == null) {
            throw new IOException("Pack not found: " + packIdentifier);
        }

        JSONArray stickers = targetPack.optJSONArray("stickers");
        if (stickers == null) return;

        if (stickers.length() - 1 < WA_MIN_STICKERS_PER_PACK) {
            throw new IllegalStateException(
                    "Can't delete — WhatsApp requires at least " + WA_MIN_STICKERS_PER_PACK
                            + " stickers per pack, and this pack would only have "
                            + (stickers.length() - 1) + " left.");
        }

        JSONArray updatedStickers = new JSONArray();
        boolean found = false;
        for (int i = 0; i < stickers.length(); i++) {
            JSONObject sticker = stickers.getJSONObject(i);
            if (!found && sticker.optString("image_file").equals(stickerFileName)) {
                found = true; // skip this one — it's the one being deleted
                continue;
            }
            updatedStickers.put(sticker);
        }
        if (!found) {
            throw new IOException("Sticker not found in pack: " + stickerFileName);
        }

        targetPack.put("stickers", updatedStickers);
        masterPacks.put(targetPackIndex, targetPack);
        masterRoot.put("sticker_packs", masterPacks);
        saveMasterContents(context, masterRoot);

        // 2. Delete the physical sticker file + its thumbnail (SAF or internal)
        String rootPath = getStickerFolderPath(context);
        String thumbName = "thumb_" + stickerFileName;

        if (isCustomPathUri(context)) {
            DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            DocumentFile packDir = root != null ? root.findFile(packIdentifier) : null;
            if (packDir != null) {
                DocumentFile stickerFile = packDir.findFile(stickerFileName);
                if (stickerFile != null && stickerFile.exists()) stickerFile.delete();
                DocumentFile thumbDir = packDir.findFile("thumbnails");
                if (thumbDir != null) {
                    DocumentFile thumbFile = thumbDir.findFile(thumbName);
                    if (thumbFile != null && thumbFile.exists()) thumbFile.delete();
                }
                // Legacy flat thumbnail location, just in case
                DocumentFile legacyThumb = packDir.findFile(thumbName);
                if (legacyThumb != null && legacyThumb.exists()) legacyThumb.delete();
            }
        } else {
            File packDir = new File(new File(rootPath), packIdentifier);
            File stickerFile = new File(packDir, stickerFileName);
            if (stickerFile.exists()) stickerFile.delete();
            File thumbFile = new File(new File(packDir, "thumbnails"), thumbName);
            if (thumbFile.exists()) thumbFile.delete();
            // Legacy flat thumbnail location, just in case
            File legacyThumb = new File(packDir, thumbName);
            if (legacyThumb.exists()) legacyThumb.delete();
        }

        // 3. Drop any stale internal-storage thumbnail mirror
        File staleMirror = new File(StickerContentProvider.getThumbMirrorDir(context, packIdentifier), thumbName);
        if (staleMirror.exists()) staleMirror.delete();

        // 4. Invalidate in-memory caches and notify listeners — this is the
        // step that was missing before: without it, the list/details screens
        // and WhatsApp's own content-provider-backed validator keep serving
        // the old sticker count until the app restarts.
        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) {
            provider.invalidateStickerPackList();
        }
        StickerUpdateManager.triggerUpdate();
    }

    public static void deleteStickerPack(Context context, String identifier) throws IOException, JSONException {
        // 1. Remove the pack from contents.json
        JSONObject masterRoot = getOrSeedMasterRoot(context);
        JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");
        if (masterPacks == null) return;

        JSONArray updatedPacks = new JSONArray();
        for (int i = 0; i < masterPacks.length(); i++) {
            JSONObject pack = masterPacks.getJSONObject(i);
            if (!pack.optString("identifier").equals(identifier)) {
                updatedPacks.put(pack);
            }
        }

        masterRoot.put("sticker_packs", updatedPacks);
        saveMasterContents(context, masterRoot);

        // 2. Delete the physical folder (SAF or internal)
        String rootPath = getStickerFolderPath(context);
        boolean success = true;

        if (isCustomPathUri(context)) {
            DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            if (root != null) {
                DocumentFile packDir = root.findFile(identifier);
                if (packDir != null && packDir.exists()) {
                    if (!packDir.delete()) {
                        Log.w(TAG, "SAF delete failed for pack: " + identifier);
                        success = false;
                    }
                } else {
                    Log.w(TAG, "Pack folder not found in SAF: " + identifier);
                    success = false;
                }
            } else {
                Log.w(TAG, "SAF root not accessible");
                success = false;
            }
        } else {
            File packDir = new File(new File(rootPath), identifier);
            if (packDir.exists()) {
                deleteRecursive(packDir);
                if (packDir.exists()) {
                    Log.w(TAG, "Internal delete failed for pack: " + identifier);
                    success = false;
                }
            } else {
                Log.w(TAG, "Pack folder not found internally: " + identifier);
                success = false;
            }
        }

        // 3. Clean up the local thumbnail mirror cache
        StickerContentProvider.deleteMirrorPack(context, identifier);

        // 4. Invalidate in‑memory caches and refresh the UI
        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) {
            provider.invalidateStickerPackList();
        }
        StickerUpdateManager.triggerUpdate();

        if (!success) {
            Log.w(TAG, "Physical folder deletion may have partially failed, but contents.json was updated.");
        }
    }

    public static boolean isAnimatedWebPPublic(Context context, String identifier, String fileName) {
        try {
            Uri uri = StickerPackLoader.getStickerAssetUri(identifier, fileName);
            WebPMetadataReader.WebPInfo info = WebPMetadataReader.read(context, uri);
            return info.isAnimated;
        } catch (Exception e) {
            android.util.Log.e(TAG, "isAnimatedWebPPublic error: " + identifier + "/" + fileName, e);
            return false;
        }
    }

    public static File exportStickerPackZip(Context context, String identifier) throws IOException, JSONException {
        JSONObject masterRoot = getOrSeedMasterRoot(context);
        JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");
        if (masterPacks == null) {
            throw new IOException("No sticker packs found");
        }

        JSONObject packJson = null;
        for (int i = 0; i < masterPacks.length(); i++) {
            JSONObject candidate = masterPacks.getJSONObject(i);
            if (identifier.equals(candidate.optString("identifier"))) {
                packJson = candidate;
                break;
            }
        }
        if (packJson == null) {
            throw new IOException("Sticker pack not found: " + identifier);
        }

        File exportDir = new File(context.getCacheDir(), "exports");
        if (!exportDir.exists()) exportDir.mkdirs();
        String safeName = identifier.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (safeName.isEmpty()) safeName = "sticker_pack";
        File exportFile = File.createTempFile(safeName + "_", ".wasticker", exportDir);

        JSONObject exportRoot = new JSONObject();
        JSONArray exportPacks = new JSONArray();
        exportPacks.put(packJson);
        exportRoot.put("sticker_packs", exportPacks);

        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(exportFile)))) {
            putZipEntry(zos, "contents.json", exportRoot.toString(2).getBytes("UTF-8"));

            String rootPath = getStickerFolderPath(context);
            DocumentFile rootDoc = isCustomPathUri(context) ? DocumentFile.fromTreeUri(context, Uri.parse(rootPath)) : null;
            DocumentFile packDirDoc = rootDoc != null ? rootDoc.findFile(identifier) : null;

            String trayFile = packJson.optString("tray_image_file", "tray.png");
            byte[] trayBytes = readPackFileBytes(context, identifier, trayFile, packDirDoc);
            if (trayBytes != null) {
                putZipEntry(zos, trayFile, trayBytes);
            }

            JSONArray stickers = packJson.optJSONArray("stickers");
            if (stickers != null) {
                for (int i = 0; i < stickers.length(); i++) {
                    JSONObject sticker = stickers.getJSONObject(i);
                    String fileName = sticker.optString("image_file", "");
                    if (fileName.isEmpty()) continue;
                    byte[] stickerBytes = readPackFileBytes(context, identifier, fileName, packDirDoc);
                    if (stickerBytes != null) {
                        putZipEntry(zos, fileName, stickerBytes);
                    }
                }
            }
        }

        return exportFile;
    }

    public static void savePack(Context context, String name, String author, String identifier,
                                List<EditStickerAdapter.StickerItem> items, Uri trayUri) throws IOException, JSONException {
        JSONObject masterRoot = getOrSeedMasterRoot(context);
        JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");
        if (masterPacks == null) {
            masterPacks = new JSONArray();
            masterRoot.put("sticker_packs", masterPacks);
        }

        JSONObject packJson = null;
        for (int i = 0; i < masterPacks.length(); i++) {
            if (masterPacks.getJSONObject(i).optString("identifier").equals(identifier)) {
                packJson = masterPacks.getJSONObject(i);
                break;
            }
        }

        if (packJson == null) {
            packJson = new JSONObject();
            packJson.put("identifier", identifier);
            packJson.put("image_data_version", "1");
            masterPacks.put(packJson);
        } else if (!packJson.has("image_data_version")) {
            packJson.put("image_data_version", "1");
        }

        packJson.put("name", name);
        packJson.put("publisher", author);
        if (!packJson.has("tray_image_file")) packJson.put("tray_image_file", "tray.png");

        boolean needsFileSystemOps = (trayUri != null);
        if (!needsFileSystemOps) {
            for (EditStickerAdapter.StickerItem item : items) {
                if (item.newUri != null || (item.packIdentifier != null && !item.packIdentifier.equals(identifier))) {
                    needsFileSystemOps = true;
                    break;
                }
            }
        }

        DocumentFile preloadedPackDir = null;
        if (needsFileSystemOps) {
            if (isCustomPathUri(context)) {
                DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(getStickerFolderPath(context)));
                if (root == null) throw new IOException("Root folder inaccessible");
                preloadedPackDir = root.findFile(identifier);
                if (preloadedPackDir == null) {
                    preloadedPackDir = root.createDirectory(identifier);
                }
            } else {
                File packDir = new File(new File(getStickerFolderPath(context)), identifier);
                if (!packDir.exists()) packDir.mkdirs();
            }
        }

        if (trayUri != null) {
            processAndSaveImage(context, trayUri, identifier, packJson.getString("tray_image_file"), true, preloadedPackDir);
        }

        JSONArray stickersArray = new JSONArray();
        for (int i = 0; i < items.size(); i++) {
            EditStickerAdapter.StickerItem item = items.get(i);

            // FIX: previously every item was force-renamed to "(i+1).webp"
            // here, regardless of its actual current filename. Packs
            // imported from tg-wa.py use "sticker_N.webp" naming, so that
            // never matched, and copyWithinStorage() (full file copy +
            // thumbnail regen) fired for every single sticker on every
            // single save — including a pure pack-rename with zero sticker
            // changes. contents.json doesn't require sequential filenames
            // (order comes from array position), so unchanged stickers
            // staying in this pack just keep their existing file untouched.
            boolean unchangedInSamePack = item.newUri == null
                    && item.packIdentifier != null
                    && item.packIdentifier.equals(identifier)
                    && item.fileName != null;

            String fileName = unchangedInSamePack ? item.fileName : (i + 1) + ".webp";

            JSONObject stickerJson = new JSONObject();
            stickerJson.put("image_file", fileName);

            JSONArray emojis = new JSONArray();
            if (item.emojis != null && !item.emojis.isEmpty()) {
                for (String e : item.emojis) emojis.put(e);
            } else {
                emojis.put("\uD83D\uDE00");
            }
            stickerJson.put("emojis", emojis);
            stickersArray.put(stickerJson);

            if (item.newUri != null) {
                processAndSaveImage(context, item.newUri, identifier, fileName, false, preloadedPackDir);
            } else if (!unchangedInSamePack && item.packIdentifier != null && item.fileName != null) {
                copyWithinStorage(context, item.packIdentifier, item.fileName, identifier, fileName);
            }
        }
        packJson.put("stickers", stickersArray);

        saveMasterContents(context, masterRoot);

        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) provider.invalidateStickerPackList();
        StickerUpdateManager.triggerUpdate();
    }

    private static void processAndSaveImage(Context context, Uri sourceUri, String packId, String fileName, boolean isTray) throws IOException {
        processAndSaveImage(context, sourceUri, packId, fileName, isTray, null);
    }

    private static void processAndSaveImage(Context context, Uri sourceUri, String packId, String fileName,
                                            boolean isTray, DocumentFile packDirDoc) throws IOException {
        String rootPath = getStickerFolderPath(context);
        if (isCustomPathUri(context)) {
            DocumentFile packDir = packDirDoc;
            if (packDir == null) {
                DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
                packDir = root != null ? root.findFile(packId) : null;
            }
            if (packDir == null) throw new IOException("Pack directory not found");
            DocumentFile destFile = packDir.findFile(fileName);
            if (destFile == null) destFile = packDir.createFile(isTray ? "image/png" : "image/webp", fileName);
            if (destFile == null) throw new IOException("Could not create file: " + fileName);

            if (isTray) {
                StickerProcessor.processTrayIcon(context, sourceUri, destFile.getUri());
            } else {
                StickerProcessor.processStaticSticker(context, sourceUri, destFile.getUri());
                generateThumbnailForSticker(context, packId, fileName);
            }
        } else {
            File packDir = new File(new File(rootPath), packId);
            File destFile = new File(packDir, fileName);
            if (isTray) {
                StickerProcessor.processTrayIcon(context, sourceUri, destFile);
            } else {
                StickerProcessor.processStaticSticker(context, sourceUri, destFile);
                generateThumbnailForSticker(context, packId, fileName);
            }
        }
    }

    private static void copyWithinStorage(Context context, String srcPackId, String srcFileName, String dstPackId, String dstFileName) throws IOException {
        String rootPath = getStickerFolderPath(context);
        if (isCustomPathUri(context)) {
            DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            DocumentFile srcDir = root != null ? root.findFile(srcPackId) : null;
            DocumentFile dstDir = root != null ? root.findFile(dstPackId) : null;
            DocumentFile srcFile = srcDir != null ? srcDir.findFile(srcFileName) : null;
            if (srcFile == null || dstDir == null) return;

            DocumentFile dstFile = dstDir.findFile(dstFileName);
            if (dstFile == null) dstFile = dstDir.createFile("image/*", dstFileName);
            if (dstFile == null) return;

            try (InputStream is = context.getContentResolver().openInputStream(srcFile.getUri());
                 OutputStream os = context.getContentResolver().openOutputStream(dstFile.getUri(), "wt")) {
                byte[] buffer = new byte[8192]; int len;
                while ((len = is.read(buffer)) > 0) os.write(buffer, 0, len);
            }
            generateThumbnailForSticker(context, dstPackId, dstFileName);
        } else {
            File srcFile = new File(new File(new File(rootPath), srcPackId), srcFileName);
            File dstFile = new File(new File(new File(rootPath), dstPackId), dstFileName);
            if (srcFile.exists()) {
                copyFile(srcFile, dstFile);
                generateThumbnailForSticker(context, dstPackId, dstFileName);
            }
        }
    }

    public static String createPackWithSticker(Context context, String name, String author, File webpFile) throws IOException, JSONException {
        String identifier = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        ensureDirectory(context, identifier);

        String rootPath = getStickerFolderPath(context);
        if (isCustomPathUri(context)) {
            DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            DocumentFile packDir = root.findFile(identifier);
            DocumentFile trayFile = packDir.createFile("image/png", "tray.png");
            DocumentFile stickerFile = packDir.createFile("image/webp", "1.webp");
            StickerProcessor.processTrayIcon(context, Uri.fromFile(webpFile), trayFile.getUri());
            copyFileToUri(context, webpFile, stickerFile.getUri());
            generateThumbnailForSticker(context, identifier, "1.webp");
        } else {
            File packDir = new File(new File(rootPath), identifier);
            StickerProcessor.processTrayIcon(webpFile, new File(packDir, "tray.png"));
            copyFile(webpFile, new File(packDir, "1.webp"));
            generateThumbnailForSticker(context, identifier, "1.webp");
        }

        JSONObject masterRoot = getOrSeedMasterRoot(context);
        JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");
        JSONObject packJson = new JSONObject();
        packJson.put("identifier", identifier);
        packJson.put("name", name);
        packJson.put("publisher", author);
        packJson.put("tray_image_file", "tray.png");
        packJson.put("image_data_version", "1");
        JSONArray stickers = new JSONArray();
        JSONObject s1 = new JSONObject();
        s1.put("image_file", "1.webp");
        s1.put("emojis", new JSONArray().put("\uD83D\uDE00"));
        stickers.put(s1);
        packJson.put("stickers", stickers);
        masterPacks.put(packJson);
        saveMasterContents(context, masterRoot);
        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) provider.invalidateStickerPackList();
        StickerUpdateManager.triggerUpdate();
        return identifier;
    }

    public static void addWebpStickerToPack(Context context, String identifier, File webpFile) throws IOException, JSONException {
        JSONObject masterRoot = getOrSeedMasterRoot(context);
        JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");
        JSONObject packJson = null;
        for (int i = 0; i < masterPacks.length(); i++) {
            if (masterPacks.getJSONObject(i).optString("identifier").equals(identifier)) {
                packJson = masterPacks.getJSONObject(i);
                break;
            }
        }
        if (packJson == null) return;

        JSONArray stickers = packJson.getJSONArray("stickers");
        String fileName = (stickers.length() + 1) + ".webp";

        String rootPath = getStickerFolderPath(context);
        if (isCustomPathUri(context)) {
            DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(rootPath));
            DocumentFile packDir = root.findFile(identifier);
            DocumentFile stickerFile = packDir.createFile("image/webp", fileName);
            copyFileToUri(context, webpFile, stickerFile.getUri());
            generateThumbnailForSticker(context, identifier, fileName);
        } else {
            File packDir = new File(new File(rootPath), identifier);
            copyFile(webpFile, new File(packDir, fileName));
            generateThumbnailForSticker(context, identifier, fileName);
        }

        JSONObject s = new JSONObject();
        s.put("image_file", fileName);
        s.put("emojis", new JSONArray().put("\uD83D\uDE00"));
        stickers.put(s);

        if (!packJson.has("image_data_version")) {
            packJson.put("image_data_version", "1");
        }

        saveMasterContents(context, masterRoot);
        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) provider.invalidateStickerPackList();
        StickerUpdateManager.triggerUpdate();
    }

    private static void copyFileToUri(Context context, File src, Uri destUri) throws IOException {
        // "wt" truncates: some providers leave trailing bytes with plain "w"
        // when overwriting a larger file.
        try (InputStream is = new FileInputStream(src);
             OutputStream os = context.getContentResolver().openOutputStream(destUri, "wt")) {
            if (os == null) throw new IOException("Cannot open output stream: " + destUri);
            byte[] buffer = new byte[8192]; int len;
            while ((len = is.read(buffer)) > 0) os.write(buffer, 0, len);
        }
    }

    // ------------------------------------------------------------------------
    //  Merge Sticker Packs
    // ------------------------------------------------------------------------

    public static void mergeStickerPacks(Context context,
                                         List<StickerPack> sourcePacks,
                                         int maxStickers) throws IOException, JSONException {
        mergeStickerPacks(context, sourcePacks, maxStickers, null);
    }

    public static void mergeStickerPacks(Context context,
                                         List<StickerPack> sourcePacks,
                                         int maxStickers,
                                         ImportProgressCallback callback) throws IOException, JSONException {
        if (sourcePacks == null || sourcePacks.size() < 2) {
            throw new IllegalArgumentException("Need at least 2 packs to merge");
        }
        boolean firstAnimated = sourcePacks.get(0).animatedStickerPack;
        for (StickerPack p : sourcePacks) {
            if (p.animatedStickerPack != firstAnimated) {
                throw new IllegalArgumentException(
                        "Cannot merge animated and static packs together");
            }
        }

        String newId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        StickerPack firstPack = sourcePacks.get(0);
        String mergedName   = firstPack.name   != null ? firstPack.name : "Merged Pack";
        String mergedAuthor = firstPack.publisher != null ? firstPack.publisher : "Unknown";

        ensureDirectory(context, newId);

        final boolean isSAF = isCustomPathUri(context);
        final String rootPath = getStickerFolderPath(context);

        DocumentFile safRoot    = isSAF ? DocumentFile.fromTreeUri(context, Uri.parse(rootPath)) : null;
        DocumentFile newPackDir = null;
        if (safRoot != null) {
            newPackDir = safRoot.findFile(newId);
            if (newPackDir == null) newPackDir = safRoot.createDirectory(newId);
        }

        JSONArray stickersArray = new JSONArray();
        int stickerIndex = 1;

        int totalToCopy = 0;
        for (StickerPack p : sourcePacks) {
            if (p.getStickers() != null) totalToCopy += p.getStickers().size();
        }
        totalToCopy = Math.min(totalToCopy, maxStickers);

        outer:
        for (StickerPack sourcePack : sourcePacks) {
            List<Sticker> stickers = sourcePack.getStickers();
            if (stickers == null) continue;

            DocumentFile srcPackDir = (safRoot != null) ? safRoot.findFile(sourcePack.identifier) : null;

            for (Sticker sticker : stickers) {
                if (stickerIndex > maxStickers) break outer;

                String destFileName = stickerIndex + ".webp";

                if (isSAF) {
                    if (srcPackDir == null || newPackDir == null) continue;
                    DocumentFile srcFile  = srcPackDir.findFile(sticker.imageFileName);
                    if (srcFile == null) continue;
                    DocumentFile destFile = newPackDir.findFile(destFileName);
                    if (destFile == null) destFile = newPackDir.createFile("image/webp", destFileName);
                    if (destFile == null) continue;
                    try (InputStream is = context.getContentResolver().openInputStream(srcFile.getUri());
                         OutputStream os = context.getContentResolver().openOutputStream(destFile.getUri(), "wt")) {
                        byte[] buf = new byte[8192]; int len;
                        while ((len = is.read(buf)) > 0) os.write(buf, 0, len);
                    }
                    generateThumbnailForSticker(context, newId, destFileName);
                } else {
                    File srcFile  = new File(new File(rootPath, sourcePack.identifier), sticker.imageFileName);
                    File destFile = new File(new File(rootPath, newId), destFileName);
                    if (!srcFile.exists()) continue;
                    copyFile(srcFile, destFile);
                    generateThumbnailForSticker(context, newId, destFileName);
                }

                JSONObject stickerJson = new JSONObject();
                stickerJson.put("image_file", destFileName);
                JSONArray emojis = new JSONArray();
                if (sticker.emojis != null && !sticker.emojis.isEmpty()) {
                    for (String e : sticker.emojis) emojis.put(e);
                } else {
                    emojis.put("\uD83D\uDE00");
                }
                stickerJson.put("emojis", emojis);
                stickersArray.put(stickerJson);

                if (callback != null) {
                    callback.onProgress(stickerIndex, totalToCopy);
                }
                stickerIndex++;
            }
        }

        if (stickersArray.length() < 3) {
            if (isSAF) {
                if (newPackDir != null) newPackDir.delete();
            } else {
                deleteRecursive(new File(rootPath, newId));
            }
            throw new IOException("Merged pack has fewer than 3 stickers. Import the source packs first.");
        }

        String trayFile = "tray.png";
        boolean trayCopied = false;
        for (StickerPack sourcePack : sourcePacks) {
            if (sourcePack.trayImageFile == null) continue;
            if (isSAF) {
                DocumentFile srcPackDir = safRoot != null ? safRoot.findFile(sourcePack.identifier) : null;
                DocumentFile srcTray    = srcPackDir != null ? srcPackDir.findFile(sourcePack.trayImageFile) : null;
                if (srcTray == null) continue;
                DocumentFile destTray = newPackDir != null ? newPackDir.findFile(trayFile) : null;
                if (destTray == null && newPackDir != null) destTray = newPackDir.createFile("image/png", trayFile);
                if (destTray == null) continue;
                try (InputStream is = context.getContentResolver().openInputStream(srcTray.getUri());
                     OutputStream os = context.getContentResolver().openOutputStream(destTray.getUri(), "wt")) {
                    byte[] buf = new byte[8192]; int len;
                    while ((len = is.read(buf)) > 0) os.write(buf, 0, len);
                }
                trayCopied = true;
            } else {
                File srcTray  = new File(new File(rootPath, sourcePack.identifier), sourcePack.trayImageFile);
                File destTray = new File(new File(rootPath, newId), trayFile);
                if (!srcTray.exists()) continue;
                copyFile(srcTray, destTray);
                trayCopied = true;
            }
            if (trayCopied) break;
        }

        JSONObject masterRoot  = getOrSeedMasterRoot(context);
        JSONArray  masterPacks = masterRoot.optJSONArray("sticker_packs");
        if (masterPacks == null) {
            masterPacks = new JSONArray();
            masterRoot.put("sticker_packs", masterPacks);
        }

        JSONObject packJson = new JSONObject();
        packJson.put("identifier",          newId);
        packJson.put("name",                mergedName);
        packJson.put("publisher",           mergedAuthor);
        packJson.put("tray_image_file",     trayFile);
        packJson.put("image_data_version",  "1");
        packJson.put("animated_sticker_pack", firstAnimated);
        packJson.put("stickers",            stickersArray);
        masterPacks.put(packJson);

        saveMasterContents(context, masterRoot);
        StickerContentProvider provider = StickerContentProvider.getInstance();
        if (provider != null) provider.invalidateStickerPackList();
        StickerUpdateManager.triggerUpdate();
    }

    // ------------------------------------------------------------------------
    //  Public delegates for chunk manager
    // ------------------------------------------------------------------------

    public static JSONObject getOrSeedMasterRootPublic(Context context)
            throws IOException, JSONException {
        return getOrSeedMasterRoot(context);
    }

    public static void saveMasterContentsPublic(Context context, JSONObject root)
            throws IOException {
        saveMasterContents(context, root);
    }

    /**
     * Public delegate for deleting thumbnails inside a pack.
     */
    public static void deleteThumbnailsForPackPublic(Context context, String packId) throws IOException {
        deleteThumbnailsForPack(context, packId);
    }

    /**
     * Public delegate for generating a single thumbnail.
     */
    public static void generateThumbnailForStickerPublic(Context context, String packId, String fileName) throws IOException {
        generateThumbnailForSticker(context, packId, fileName);
    }

    /**
     * Background migration: auto-fix animated pack flags.
     * Gated to run only once (until invalidated), since it has to open and
     * parse the WebP header of every static sticker to check for animation.
     * Running this unconditionally on every cold start was the cause of slow
     * app launches as the sticker library grew.
     */
    public static void fixAnimatedPackFlagsIfNeeded(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (prefs.getBoolean(KEY_ANIMATED_FLAGS_FIXED, false)) return;
        try {
            JSONObject masterRoot = getOrSeedMasterRoot(context);
            JSONArray masterPacks = masterRoot.optJSONArray("sticker_packs");
            if (masterPacks == null) return;

            boolean modified = false;
            String rootPath = getStickerFolderPath(context);
            boolean isSAF = isCustomPathUri(context);
            DocumentFile safRoot = isSAF ? DocumentFile.fromTreeUri(context, Uri.parse(rootPath)) : null;

            for (int i = 0; i < masterPacks.length(); i++) {
                JSONObject packJson = masterPacks.getJSONObject(i);
                boolean isAnimatedFlag = packJson.optBoolean("animated_sticker_pack", false);
                if (isAnimatedFlag) continue;

                String identifier = packJson.optString("identifier");
                if (identifier == null || identifier.trim().isEmpty()) continue;

                JSONArray stickers = packJson.optJSONArray("stickers");
                if (stickers == null) continue;

                boolean hasAnimatedSticker = false;
                DocumentFile packDirDoc = (safRoot != null) ? safRoot.findFile(identifier) : null;
                File packDirFile = isSAF ? null : new File(new File(rootPath), identifier);

                for (int s = 0; s < stickers.length(); s++) {
                    String imageFile = stickers.getJSONObject(s).optString("image_file");
                    if (imageFile == null || imageFile.trim().isEmpty()) continue;

                    StickerInfoAdapter.WebPInfo info = null;
                    if (isSAF) {
                        if (packDirDoc != null) {
                            DocumentFile fileDoc = packDirDoc.findFile(imageFile);
                            if (fileDoc != null && fileDoc.exists()) {
                                info = StickerInfoAdapter.readWebPInfo(context, fileDoc.getUri());
                            }
                        }
                    } else {
                        File file = new File(packDirFile, imageFile);
                        if (file.exists()) {
                            info = StickerInfoAdapter.readWebPInfo(file);
                        }
                    }

                    if (info != null && info.isAnimated) {
                        hasAnimatedSticker = true;
                        break;
                    }
                }

                if (hasAnimatedSticker) {
                    packJson.put("animated_sticker_pack", true);
                    modified = true;
                    Log.i("WastickerParser", "Auto-fixed animated_sticker_pack flag to true for pack: " + identifier);
                }
            }

            if (modified) {
                saveMasterContents(context, masterRoot);
                StickerContentProvider provider = StickerContentProvider.getInstance();
                if (provider != null) {
                    provider.invalidateStickerPackList();
                }
                context.getContentResolver().notifyChange(StickerContentProvider.AUTHORITY_URI, null);
            }
            prefs.edit().putBoolean(KEY_ANIMATED_FLAGS_FIXED, true).apply();
        } catch (Exception e) {
            Log.e("WastickerParser", "Failed to auto-fix animated pack flags", e);
        }
    }
}