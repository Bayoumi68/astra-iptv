package com.egtv.one;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.BadParcelableException;
import android.os.Bundle;
import android.os.Environment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class AccountDocument {
    static final String MIME = "text/plain";
    private static final int FILE_LIMIT = 16 * 1024;
    private static final String[] STORAGE_ROOTS = {
            "/storage", "/sdcard", "/mnt/sdcard", "/mnt/media_rw",
            "/usb", "/mnt/usb", "/mnt/usb_storage", "/mnt/usbhost"
    };

    private AccountDocument() {}

    static final class Selection {
        final Uri uri;
        final String text;

        private Selection(Uri uri, String text) {
            this.uri = uri;
            this.text = text;
        }
    }

    static Selection fromPicker(Intent result) {
        return selectedDocument(result, true);
    }

    static Selection fromFileManager(Intent intent) {
        if (intent == null) return null;
        String action = intent.getAction();
        if (!Intent.ACTION_VIEW.equals(action) && !Intent.ACTION_SEND.equals(action)) return null;
        if (Intent.ACTION_SEND.equals(action) && !MIME.equals(intent.getType())) return null;
        return selectedDocument(intent, false);
    }

    static Selection restore(Uri uri) {
        return uriSelection(uri, true);
    }

    private static Selection selectedDocument(Intent intent, boolean allowFile) {
        if (intent == null) return null;

        Selection selected = uriSelection(intent.getData(), allowFile);
        if (selected != null) return selected;

        ClipData clip = intent.getClipData();
        CharSequence clipText = null;
        if (clip != null && clip.getItemCount() == 1) {
            ClipData.Item item = clip.getItemAt(0);
            selected = uriSelection(item.getUri(), allowFile);
            if (selected != null) return selected;
            clipText = item.getText();
        }

        try {
            Bundle extras = intent.getExtras();
            if (extras != null) {
                selected = uriSelection(extras.get(Intent.EXTRA_STREAM), allowFile);
                if (selected != null) return selected;
                if (allowFile) {
                    for (String key : new String[]{"file_path", "filepath", "path"}) {
                        selected = uriSelection(extras.get(key), true);
                        if (selected != null) return selected;
                    }
                }
                CharSequence text = extras.getCharSequence(Intent.EXTRA_TEXT);
                if (text != null && text.length() > 0) return textSelection(text);
            }
        } catch (BadParcelableException malformed) {
            // A malformed extra does not invalidate a usable clip.
        }
        return textSelection(clipText);
    }

    private static Selection uriSelection(Object value, boolean allowFile) {
        Uri uri;
        if (value instanceof Uri) {
            uri = (Uri) value;
        } else if (allowFile && value instanceof String && ((String) value).length() <= FILE_LIMIT) {
            uri = Uri.parse((String) value);
        } else {
            return null;
        }
        if (allowFile && uri.getScheme() == null) {
            String path = uri.getPath();
            if (path != null && path.startsWith("/")) uri = Uri.fromFile(new File(path));
        }
        return usable(uri, allowFile) ? new Selection(uri, null) : null;
    }

    private static Selection textSelection(CharSequence text) {
        if (text == null || text.length() == 0 || text.length() > FILE_LIMIT) return null;
        return new Selection(null, text.toString());
    }

    private static boolean usable(Uri uri, boolean allowFile) {
        if (uri == null) return false;
        if ("content".equals(uri.getScheme())) return true;
        if (!allowFile || !"file".equals(uri.getScheme())) return false;
        String name = uri.getLastPathSegment();
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".txt");
    }

    static SourceAccount.Fields read(Context context, Selection selection) throws IOException {
        if (selection.text != null) {
            byte[] bytes = selection.text.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > FILE_LIMIT) throw new IOException("Account text is larger than 16 KiB");
            return SourceAccount.readDocument(bytes);
        }
        Uri uri = selection.uri;
        if (!usable(uri, true)) throw new IOException("Unsupported account document URI");
        if ("file".equals(uri.getScheme())) {
            return read(new FileInputStream(checkedPickerFile(uri)));
        }
        InputStream input;
        try {
            input = context.getContentResolver().openInputStream(uri);
        } catch (IllegalArgumentException unavailable) {
            throw new IOException("Account document could not be opened", unavailable);
        }
        return read(input);
    }

    private static File checkedPickerFile(Uri uri) throws IOException {
        String path = uri.getPath();
        if (path == null || !path.startsWith("/")) throw new IOException("Invalid file path");
        File file = new File(path).getCanonicalFile();
        if (!file.isFile() || !file.getName().toLowerCase(Locale.ROOT).endsWith(".txt")) {
            throw new IOException("Expected a text file");
        }
        if (below(file, Environment.getExternalStorageDirectory())) return file;
        for (String root : STORAGE_ROOTS) {
            if (below(file, new File(root))) return file;
        }
        throw new IOException("File is outside shared storage");
    }

    private static boolean below(File canonicalFile, File storageRoot) {
        if (storageRoot == null) return false;
        try {
            File root = storageRoot.getCanonicalFile();
            return root.isDirectory() && root.getParent() != null
                    && canonicalFile.getPath().startsWith(root.getPath() + File.separator);
        } catch (IOException unavailable) {
            return false;
        }
    }

    static SourceAccount.Fields read(InputStream input) throws IOException {
        if (input == null) throw new IOException("Account document is unavailable");
        try (InputStream stream = input) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[2048];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                if (data.size() + count > FILE_LIMIT) {
                    throw new IOException("Account document is larger than 16 KiB");
                }
                data.write(buffer, 0, count);
            }
            return SourceAccount.readDocument(data.toByteArray());
        }
    }
}
