package com.kawai.mochi;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Lists a SAF folder with ONE provider query. DocumentFile.listFiles() + getName()/
 * isDirectory()/length() costs a separate binder call per file per property — tens of
 * thousands of calls for a full library, which made loads crawl and got the app killed
 * for "excessive binder traffic".
 */
final class SafLister {
    static final class Entry {
        final String name;
        final Uri uri;
        final boolean isDirectory;
        final long size;

        Entry(String name, Uri uri, boolean isDirectory, long size) {
            this.name = name;
            this.uri = uri;
            this.isDirectory = isDirectory;
            this.size = size;
        }
    }

    private SafLister() {}

    /** @param dirUri a document-in-tree URI (e.g. DocumentFile.fromTreeUri(...).getUri()). */
    @NonNull
    static List<Entry> list(@NonNull Context context, @NonNull Uri dirUri) {
        List<Entry> out = new ArrayList<>();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                dirUri, DocumentsContract.getDocumentId(dirUri));
        String[] cols = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
        };
        try (Cursor c = context.getContentResolver().query(children, cols, null, null, null)) {
            if (c == null) return out;
            while (c.moveToNext()) {
                String name = c.getString(1);
                if (name == null) continue;
                Uri uri = DocumentsContract.buildDocumentUriUsingTree(dirUri, c.getString(0));
                boolean dir = DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2));
                long size = c.isNull(3) ? 0L : c.getLong(3);
                out.add(new Entry(name, uri, dir, size));
            }
        }
        return out;
    }
}
