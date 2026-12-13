package android.os;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;

/** Descriptor boundary uses a real host input stream; no Binder/Android descriptor claims. */
public final class ParcelFileDescriptor implements AutoCloseable {
    public static final int MODE_READ_ONLY = 268435456;
    public static int opens;
    private final InputStream input;

    private ParcelFileDescriptor(InputStream stream) { input = stream; }
    public static ParcelFileDescriptor open(File file, int mode) throws FileNotFoundException {
        if (mode != MODE_READ_ONLY) throw new AssertionError("Non-read-only descriptor");
        opens++;
        return new ParcelFileDescriptor(new FileInputStream(file));
    }
    public static ParcelFileDescriptor dup(FileDescriptor orig) throws IOException {
        if (orig == null || !orig.valid()) throw new IOException("Invalid descriptor");
        FileInputStream reader = new FileInputStream(orig);
        ByteArrayOutputStream copy = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = reader.read(buffer)) != -1) copy.write(buffer, 0, count);
        opens++;
        return new ParcelFileDescriptor(new ByteArrayInputStream(copy.toByteArray()));
    }
    public byte[] readAll() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64];
        int count;
        while ((count = input.read(buffer)) != -1) out.write(buffer, 0, count);
        return out.toByteArray();
    }
    public void close() throws IOException { input.close(); }
}
