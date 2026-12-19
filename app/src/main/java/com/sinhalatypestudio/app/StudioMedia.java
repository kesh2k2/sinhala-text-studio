package com.sinhalatypestudio.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import androidx.activity.result.ActivityResult;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;

@CapacitorPlugin(name = "StudioMedia")
public class StudioMedia extends Plugin {
    private static final String PREFS = "studio_export";
    private static final String FOLDER_URI = "folder_uri";
    private final Map<String, File> pendingShares = new HashMap<>();

    @PluginMethod
    public void pickFolder(PluginCall call) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(call, intent, "folderResult");
    }

    @ActivityCallback
    private void folderResult(PluginCall call, ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null
            || result.getData().getData() == null) {
            JSObject response = new JSObject();
            response.put("cancelled", true);
            call.resolve(response);
            return;
        }
        Uri uri = result.getData().getData();
        int flags = result.getData().getFlags()
            & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            getContext().getContentResolver().takePersistableUriPermission(uri, flags);
            getContext().getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                .edit().putString(FOLDER_URI, uri.toString()).apply();
            JSObject response = new JSObject();
            response.put("uri", uri.toString());
            response.put("name", queryName(DocumentsContract.buildDocumentUriUsingTree(
                uri, DocumentsContract.getTreeDocumentId(uri)
            )));
            response.put("cancelled", false);
            call.resolve(response);
        } catch (Exception error) {
            call.reject("Could not retain access to the selected folder", error);
        }
    }

    @PluginMethod
    public void getFolder(PluginCall call) {
        String value = getContext().getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
            .getString(FOLDER_URI, null);
        JSObject response = new JSObject();
        if (value != null) {
            Uri uri = Uri.parse(value);
            try (Cursor cursor = getContext().getContentResolver().query(
                DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)),
                new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID}, null, null, null
            )) {
                if (cursor == null || !cursor.moveToFirst()) throw new Exception("Folder is unavailable");
                response.put("uri", value);
                response.put("name", queryName(DocumentsContract.buildDocumentUriUsingTree(
                    uri, DocumentsContract.getTreeDocumentId(uri)
                )));
                response.put("available", true);
            } catch (Exception error) {
                getContext().getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                    .edit().remove(FOLDER_URI).apply();
                response.put("available", false);
            }
        } else {
            response.put("available", false);
        }
        call.resolve(response);
    }

    @PluginMethod
    public void save(PluginCall call) {
        final String name = call.getString("name");
        final String mime = call.getString("mime");
        final String data = call.getString("data");
        final String destination = call.getString("destination", "gallery");
        if (name == null || data == null || !validMime(mime)) {
            call.reject("Export image data, filename, or format is invalid");
            return;
        }
        new Thread(() -> {
            Uri uri = null;
            try {
                byte[] bytes = Base64.decode(data, Base64.DEFAULT);
                validateImage(bytes, mime);
                String safeName = uniqueName(withExtension(sanitizeName(name), mime), destination);
                if ("folder".equals(destination)) {
                    uri = saveToFolder(safeName, mime, bytes);
                } else {
                    if (Build.VERSION.SDK_INT < 29) {
                        throw new Exception("Gallery and Downloads require Android 10 or newer");
                    }
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, safeName);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    Uri collection;
                    if ("downloads".equals(destination)) {
                        collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Sinhala Type Studio");
                    } else if ("gallery".equals(destination)) {
                        collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Sinhala Type Studio");
                    } else {
                        throw new Exception("Unknown export destination");
                    }
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    uri = getContext().getContentResolver().insert(collection, values);
                    if (uri == null) throw new Exception("Could not create the destination image");
                    writeUri(uri, bytes);
                    ContentValues complete = new ContentValues();
                    complete.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    if (getContext().getContentResolver().update(uri, complete, null, null) != 1) {
                        throw new Exception("Could not finalize the saved image");
                    }
                }
                JSObject response = new JSObject();
                response.put("uri", uri.toString());
                response.put("name", queryName(uri));
                response.put("destination", destination);
                call.resolve(response);
            } catch (Exception error) {
                if (uri != null) {
                    try {
                        getContext().getContentResolver().delete(uri, null, null);
                    } catch (Exception cleanupError) {
                        error.addSuppressed(cleanupError);
                    }
                }
                call.reject("Could not save image: " + error.getMessage(), error);
            }
        }).start();
    }

    @PluginMethod
    public void share(PluginCall call) {
        String name = call.getString("name");
        String mime = call.getString("mime");
        String data = call.getString("data");
        if (name == null || data == null || !validMime(mime)) {
            call.reject("Share image data, filename, or format is invalid");
            return;
        }
        new Thread(() -> {
            try {
                byte[] bytes = Base64.decode(data, Base64.DEFAULT);
                validateImage(bytes, mime);
                File file = new File(getContext().getCacheDir(), "share-" + System.nanoTime()
                    + extensionForMime(mime));
                try (FileOutputStream stream = new FileOutputStream(file)) {
                    stream.write(bytes);
                    stream.flush();
                    if (file.length() != bytes.length || file.length() == 0) {
                        throw new Exception("Temporary image is incomplete");
                    }
                }
                synchronized (pendingShares) {
                    pendingShares.put(call.getCallbackId(), file);
                }
                Uri uri = FileProvider.getUriForFile(
                    getContext(), getContext().getPackageName() + ".fileprovider", file
                );
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType(mime);
                send.putExtra(Intent.EXTRA_STREAM, uri);
                send.setClipData(android.content.ClipData.newRawUri("image", uri));
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Intent chooser = Intent.createChooser(send, "Share image");
                getBridge().executeOnMainThread(() -> startActivityForResult(call, chooser, "shareResult"));
            } catch (Exception error) {
                synchronized (pendingShares) {
                    File file = pendingShares.remove(call.getCallbackId());
                    if (file != null) file.delete();
                }
                call.reject("Could not prepare image for sharing", error);
            }
        }).start();
    }

    @ActivityCallback
    private void shareResult(PluginCall call, ActivityResult result) {
        File file;
        synchronized (pendingShares) {
            file = pendingShares.remove(call.getCallbackId());
        }
        JSObject response = new JSObject();
        response.put("cancelled", result.getResultCode() == Activity.RESULT_CANCELED);
        call.resolve(response);
        if (file != null) {
            new Handler(Looper.getMainLooper()).postDelayed(file::delete, 10 * 60 * 1000L);
        }
    }

    private Uri saveToFolder(String name, String mime, byte[] bytes) throws Exception {
        String value = getContext().getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
            .getString(FOLDER_URI, null);
        if (value == null) throw new Exception("Choose a folder before exporting");
        Uri tree = Uri.parse(value);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree)
        );
        Uri file = DocumentsContract.createDocument(
            getContext().getContentResolver(), parent, mime, name
        );
        if (file == null) throw new Exception("The selected folder is unavailable");
        try {
            writeUri(file, bytes);
            return file;
        } catch (Exception error) {
            getContext().getContentResolver().delete(file, null, null);
            throw error;
        }
    }

    private void writeUri(Uri uri, byte[] bytes) throws Exception {
        try (OutputStream stream = getContext().getContentResolver().openOutputStream(uri, "w")) {
            if (stream == null) throw new Exception("Could not open the destination image");
            stream.write(bytes);
            stream.flush();
        }
        try (Cursor cursor = getContext().getContentResolver().query(
            uri, new String[]{OpenableColumns.SIZE}, null, null, null
        )) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)
                && cursor.getLong(0) != bytes.length) {
                throw new Exception("The saved image is incomplete");
            }
        }
    }

    private String uniqueName(String name, String destination) {
        String base = name;
        String extension = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            extension = name.substring(dot);
        }
        String candidate = name;
        int suffix = 2;
        while (exists(candidate, destination)) {
            candidate = base + " (" + suffix++ + ")" + extension;
        }
        return candidate;
    }

    private boolean exists(String name, String destination) {
        Uri collection;
        if ("gallery".equals(destination)) {
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        } else if ("downloads".equals(destination)) {
            collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        } else {
            String value = getContext().getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                .getString(FOLDER_URI, null);
            if (value == null) return false;
            try {
                Uri tree = Uri.parse(value);
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree)
                );
                try (Cursor cursor = getContext().getContentResolver().query(
                    children, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null
                )) {
                    while (cursor != null && cursor.moveToNext()) {
                        if (name.equals(cursor.getString(0))) return true;
                    }
                }
            } catch (Exception ignored) {
                return false;
            }
            return false;
        }
        try (Cursor cursor = getContext().getContentResolver().query(
            collection, new String[]{MediaStore.MediaColumns.DISPLAY_NAME},
            MediaStore.MediaColumns.DISPLAY_NAME + "=?", new String[]{name}, null
        )) {
            return cursor != null && cursor.moveToFirst();
        } catch (Exception ignored) {
            return false;
        }
    }

    private String queryName(Uri uri) {
        try (Cursor cursor = getContext().getContentResolver().query(
            uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null
        )) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        } catch (Exception ignored) {}
        return "Image";
    }

    private String sanitizeName(String name) {
        String safe = name.replaceAll("[/\\\\\\p{Cntrl}]", "_").trim();
        return safe.isEmpty() ? "Sinhala Type Studio.png" : safe;
    }

    private String withExtension(String name, String mime) {
        String base = name.replaceFirst("\\.[^.]*$", "");
        return base + extensionForMime(mime);
    }

    private boolean validMime(String mime) {
        return "image/png".equals(mime) || "image/jpeg".equals(mime) || "image/webp".equals(mime);
    }

    private String extensionForMime(String mime) {
        if ("image/jpeg".equals(mime)) return ".jpg";
        if ("image/webp".equals(mime)) return ".webp";
        return ".png";
    }

    private void validateImage(byte[] bytes, String mime) throws Exception {
        if (bytes.length == 0) throw new Exception("Image data is empty");
        boolean valid;
        if ("image/png".equals(mime)) {
            valid = bytes.length >= 8 && (bytes[0] & 0xff) == 0x89 && bytes[1] == 0x50
                && bytes[2] == 0x4e && bytes[3] == 0x47;
        } else if ("image/jpeg".equals(mime)) {
            valid = bytes.length >= 3 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xff) == 0xd8
                && (bytes[2] & 0xff) == 0xff;
        } else {
            valid = bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I'
                && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
        }
        if (!valid) throw new Exception("Image data does not match the selected format");
    }
}
