using System.Globalization;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace MonitorApp.Core;

public static class MonitorSecurity
{
    public static bool Matches(string? text, string pattern)
    {
        if (text is null) return false;
        return Regex.IsMatch(text, @"\A(?:" + pattern + @")\z", RegexOptions.CultureInvariant);
    }

    public static string Sha256Hex(ReadOnlySpan<byte> data)
    {
        Span<byte> hash = stackalloc byte[32];
        SHA256.HashData(data, hash);
        return Convert.ToHexString(hash).ToLowerInvariant();
    }

    public static string Sha256Hex(string value) =>
        Sha256Hex(Encoding.UTF8.GetBytes(value));

    public static string Base64Url(ReadOnlySpan<byte> bytes) =>
        Convert.ToBase64String(bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    public static string CreateVerifier()
    {
        Span<byte> random = stackalloc byte[32];
        RandomNumberGenerator.Fill(random);
        return Base64Url(random);
    }

    public static string Challenge(string verifier)
    {
        Span<byte> hash = stackalloc byte[32];
        SHA256.HashData(Encoding.ASCII.GetBytes(verifier), hash);
        return Base64Url(hash);
    }

    private static readonly HashSet<string> ReservedDeviceNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    };

    public static string SafeFileName(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return "附件";
        var sb = new StringBuilder(raw.Length);
        foreach (var ch in raw)
        {
            if (char.IsControl(ch)
                || CharUnicodeInfo.GetUnicodeCategory(ch) == UnicodeCategory.Format
                || ch is '/' or '\\' or ':' or '*' or '?' or '"' or '<' or '>' or '|')
            {
                sb.Append('_');
            }
            else
            {
                sb.Append(ch);
            }
        }
        var cleaned = sb.ToString().Trim('.', ' ');
        if (string.IsNullOrEmpty(cleaned)) return "附件";
        var dot = cleaned.IndexOf('.');
        var stem = (dot >= 0 ? cleaned[..dot] : cleaned).TrimEnd('.', ' ');
        if (ReservedDeviceNames.Contains(stem))
        {
            cleaned = "_" + cleaned;
        }
        return cleaned.Length <= 180 ? cleaned : cleaned[..180].TrimEnd('.', ' ');
    }

    /// <summary>
    /// Returns true if <paramref name="path"/> or any existing ancestor directory is an NTFS ReparsePoint (symlink or junction).
    /// </summary>
    public static bool HasReparsePoint(string? path)
    {
        if (string.IsNullOrWhiteSpace(path)) return true;
        try
        {
            var current = Path.GetFullPath(path);
            var root = Path.GetPathRoot(current);
            while (!string.IsNullOrEmpty(current))
            {
                if (File.Exists(current) || Directory.Exists(current))
                {
                    var attrs = File.GetAttributes(current);
                    if ((attrs & FileAttributes.ReparsePoint) != 0)
                        return true;
                }
                if (!string.IsNullOrEmpty(root) && string.Equals(
                        current.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar),
                        root.TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar),
                        StringComparison.OrdinalIgnoreCase))
                {
                    break;
                }
                var parent = Path.GetDirectoryName(current);
                if (string.IsNullOrEmpty(parent) || string.Equals(parent, current, StringComparison.OrdinalIgnoreCase))
                    break;
                current = parent;
            }
            return false;
        }
        catch
        {
            return true;
        }
    }

    public static async Task WriteBytesAtomicallyNoReparseAsync(string targetPath, byte[] data, CancellationToken ct = default)
    {
        var full = Path.GetFullPath(targetPath);
        var dir = Path.GetDirectoryName(full) ?? throw new IOException("目标保存目录无效");
        if (!Directory.Exists(dir))
            Directory.CreateDirectory(dir);
        if (HasReparsePoint(dir) || (File.Exists(full) && HasReparsePoint(full)))
            throw new IOException("目标路径包含符号链接或目录联接点，已拒绝写入");

        var temp = Path.Combine(dir, $".monitor-dl-{Guid.NewGuid():N}.tmp");
        try
        {
            await using (var fs = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None, 32768, useAsync: true))
            {
                await fs.WriteAsync(data, ct).ConfigureAwait(false);
                await fs.FlushAsync(ct).ConfigureAwait(false);
            }
            if (File.Exists(full) && HasReparsePoint(full))
                throw new IOException("目标路径状态变化，已中止覆盖");
            File.Move(temp, full, overwrite: true);
        }
        finally
        {
            try { if (File.Exists(temp)) File.Delete(temp); } catch { }
        }
    }
}

public static class DpapiVault
{
    private static string VaultDirectory(string origin)
    {
        var normalized = ServerOrigin.Normalize(origin)
            ?? throw new InvalidOperationException("请先填写有效的 HTTPS 服务器地址");
        var scope = MonitorSecurity.Sha256Hex(normalized);
        return Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "Monitor", "vault-v1", scope);
    }

    private static string EntryPath(string origin, string key)
    {
        var keyHash = MonitorSecurity.Sha256Hex(key);
        return Path.Combine(VaultDirectory(origin), keyHash + ".bin");
    }

    public static T? Read<T>(string origin, string key)
    {
        var path = EntryPath(origin, key);
        if (!File.Exists(path) || MonitorSecurity.HasReparsePoint(path)) return default;
        try
        {
            var encrypted = File.ReadAllBytes(path);
            var entropy = Encoding.UTF8.GetBytes("MonitorVaultV1:" + ServerOrigin.Normalize(origin) + ":" + key);
            var plain = ProtectedData.Unprotect(encrypted, entropy, DataProtectionScope.CurrentUser);
            return JsonSerializer.Deserialize<T>(plain);
        }
        catch (Exception ex) when (ex is CryptographicException or JsonException)
        {
            try { File.Delete(path); } catch { }
            return default;
        }
        catch
        {
            // Transient file sharing/IO failure must not wipe stored login credentials.
            return default;
        }
    }

    public static void Write<T>(string origin, string key, T value)
    {
        var path = EntryPath(origin, key);
        var dir = Path.GetDirectoryName(path)!;
        Directory.CreateDirectory(dir);
        if (MonitorSecurity.HasReparsePoint(dir) || (File.Exists(path) && MonitorSecurity.HasReparsePoint(path)))
            throw new IOException("凭据存储路径包含不安全的重解析点");

        var plain = JsonSerializer.SerializeToUtf8Bytes(value);
        var entropy = Encoding.UTF8.GetBytes("MonitorVaultV1:" + ServerOrigin.Normalize(origin) + ":" + key);
        var encrypted = ProtectedData.Protect(plain, entropy, DataProtectionScope.CurrentUser);
        var temp = $"{path}.{Guid.NewGuid():N}.tmp";
        try
        {
            using (var fs = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                fs.Write(encrypted);
                fs.Flush(flushToDisk: true);
            }
            File.Move(temp, path, overwrite: true);
        }
        finally
        {
            try { if (File.Exists(temp)) File.Delete(temp); } catch { }
        }
    }

    public static void Remove(string origin, string key)
    {
        var path = EntryPath(origin, key);
        if (File.Exists(path) && !MonitorSecurity.HasReparsePoint(path))
        {
            try { File.Delete(path); } catch { }
        }
    }
}
