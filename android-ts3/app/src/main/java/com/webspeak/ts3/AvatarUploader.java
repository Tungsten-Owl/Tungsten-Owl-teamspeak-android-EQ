package com.webspeak.ts3;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Turns a gallery image into a JPEG that fits TeamSpeak's avatar limit. */
final class AvatarUploader {
    /** i_client_max_avatar_filesize is 200000 bytes for a Server Admin. */
    static final int MAX_BYTES = 200_000;
    private static final int MAX_EDGE = 256;

    private AvatarUploader() {
    }

    static byte[] prepare(Context context, Uri uri) throws IOException {
        if (uri == null) throw new IOException(context.getString(R.string.avatar_error_no_image));

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream input = open(context, uri)) {
            BitmapFactory.decodeStream(input, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException(context.getString(R.string.avatar_error_read));
        }

        int sample = 1;
        while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        Bitmap decoded;
        try (InputStream input = open(context, uri)) {
            decoded = BitmapFactory.decodeStream(input, null, options);
        }
        if (decoded == null) throw new IOException(context.getString(R.string.avatar_error_decode));

        Bitmap oriented = orient(context, uri, decoded);
        if (oriented != decoded) decoded.recycle();

        int width = oriented.getWidth();
        int height = oriented.getHeight();
        float scale = Math.min(1f, MAX_EDGE / (float) Math.max(width, height));
        Bitmap scaled = oriented;
        if (scale < 1f) {
            scaled = Bitmap.createScaledBitmap(oriented,
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), true);
            if (scaled != oriented) oriented.recycle();
        }

        // JPEG has no alpha: flatten onto white so transparent PNGs do not
        // become black rectangles on other clients.
        Bitmap flat = Bitmap.createBitmap(scaled.getWidth(), scaled.getHeight(),
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(flat);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(scaled, 0f, 0f, null);
        if (scaled != flat) scaled.recycle();

        byte[] result = compress(flat, 90);
        if (result.length > MAX_BYTES) result = compress(flat, 80);
        if (result.length > MAX_BYTES) result = compress(flat, 70);
        if (result.length > MAX_BYTES) {
            int edge = Math.max(1, Math.round(MAX_EDGE * 0.75f));
            float factor = edge / (float) Math.max(flat.getWidth(), flat.getHeight());
            int smallWidth = Math.max(1, Math.round(flat.getWidth() * factor));
            int smallHeight = Math.max(1, Math.round(flat.getHeight() * factor));
            Bitmap smaller = Bitmap.createScaledBitmap(flat, smallWidth, smallHeight, true);
            flat.recycle();
            flat = smaller;
            result = compress(flat, 75);
        }
        flat.recycle();
        if (result.length > MAX_BYTES) {
            throw new IOException(context.getString(R.string.avatar_error_too_large));
        }
        return result;
    }

    private static byte[] compress(Bitmap bitmap, int quality) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output);
        return output.toByteArray();
    }

    private static Bitmap orient(Context context, Uri uri, Bitmap source) {
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream input = open(context, uri)) {
            ExifInterface exif = new ExifInterface(input);
            orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
        } catch (Throwable ignored) {
            return source;
        }
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.postRotate(90f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.postRotate(180f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.postRotate(270f);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.postScale(1f, -1f);
                break;
            default:
                return source;
        }
        try {
            Bitmap rotated = Bitmap.createBitmap(source, 0, 0,
                    source.getWidth(), source.getHeight(), matrix, true);
            return rotated == null ? source : rotated;
        } catch (Throwable ignored) {
            return source;
        }
    }

    private static InputStream open(Context context, Uri uri) throws IOException {
        InputStream input = context.getContentResolver().openInputStream(uri);
        if (input == null) throw new IOException(context.getString(R.string.avatar_error_open));
        return input;
    }
}