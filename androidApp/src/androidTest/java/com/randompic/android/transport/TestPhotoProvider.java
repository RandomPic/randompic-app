package com.randompic.android.transport;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Serves {@code content://<authority>/<size>} as a photo of {@code size} bytes made by
 * {@link #photoBytes}, from another process, as the photo picker does.
 *
 * <p>Java on purpose: the provider runs in the test APK's own process, whose class path holds no
 * Kotlin standard library (the build leaves it in the app's APK only).
 */
public final class TestPhotoProvider extends ContentProvider {

    public static byte[] photoBytes(int size) {
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) bytes[i] = (byte) (i % 13);
        return bytes;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        int size;
        try {
            size = Integer.parseInt(uri.getLastPathSegment());
        } catch (NumberFormatException e) {
            throw new FileNotFoundException(uri.toString());
        }
        File file = new File(getContext().getCacheDir(), "photo-" + size + ".jpg");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(photoBytes(size));
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return "image/jpeg"; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
