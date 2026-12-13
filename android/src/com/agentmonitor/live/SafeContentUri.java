package com.agentmonitor.live;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.system.StructStat;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Guards external document picker URIs against Confused-Deputy redirection into
 * Monitor's own ContentProviders or private sandbox files via UID/authority checks.
 */
final class SafeContentUri {
    private SafeContentUri() { }

    private static void verifyExternalAuthority(Context context, Uri uri) throws IOException {
        if (context == null || uri == null || !"content".equals(uri.getScheme())) {
            throw new IOException("请选择有效的系统文件位置");
        }
        String authority = uri.getAuthority();
        String pkg = context.getPackageName();
        if (authority == null || authority.isEmpty()
                || (pkg != null && !pkg.isEmpty() && (authority.equals(pkg) || authority.startsWith(pkg + ".")))) {
            throw new IOException("不允许访问应用内部存储路径");
        }
    }

    private static void verifyExternalFd(ParcelFileDescriptor pfd) throws IOException {
        if (pfd == null) {
            throw new IOException("无法打开所选文件");
        }
        boolean ok = false;
        try {
            StructStat stat = Os.fstat(pfd.getFileDescriptor());
            if (stat != null && stat.st_uid == Process.myUid()) {
                throw new IOException("不允许读写应用私有目录文件");
            }
            ok = true;
        } catch (ErrnoException err) {
            throw new IOException("无法校验所选文件权限", err);
        } finally {
            if (!ok) {
                try { pfd.close(); } catch (IOException ignored) { }
            }
        }
    }

    static InputStream openExternalInput(Context context, Uri uri) throws IOException {
        verifyExternalAuthority(context, uri);
        ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r");
        if (pfd == null) throw new IOException("无法读取所选文件");
        verifyExternalFd(pfd);
        return new ParcelFileDescriptor.AutoCloseInputStream(pfd);
    }

    static OutputStream openExternalOutput(Context context, Uri uri) throws IOException {
        verifyExternalAuthority(context, uri);
        ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "wt");
        if (pfd == null) throw new IOException("无法写入这个位置");
        verifyExternalFd(pfd);
        return new ParcelFileDescriptor.AutoCloseOutputStream(pfd);
    }
}
