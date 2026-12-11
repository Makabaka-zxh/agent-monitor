using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;

namespace MonitorApp.Core;

/// <summary>
/// Feedback, support and download destinations shared by the account page and the first-run guide.
/// Diagnostics never include server addresses, tokens, account names, task titles or paths.
/// </summary>
public static class FeedbackChannel
{
    public const string Repository = "https://github.com/Makabaka-zxh/agent-monitor";
    public const string Releases = Repository + "/releases/latest";
    public const string Issues = Repository + "/issues";
    public const string DeploymentGuide = Repository + "/blob/main/docs/DEPLOYMENT.md";

    /// <summary>Maintainer support inbox. Leave empty to hide the e-mail option until one is configured.</summary>
    public const string SupportEmail = "monitor_support@makabaka.dev";

    public static bool EmailAvailable => SupportEmail.Contains('@');

    public static string AppVersion()
    {
        var asm = typeof(FeedbackChannel).Assembly;
        var info = asm.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion;
        if (!string.IsNullOrWhiteSpace(info))
        {
            var plus = info.IndexOf('+');
            return "v" + (plus > 0 ? info[..plus] : info);
        }
        var v = asm.GetName().Version;
        return v is null ? "unknown" : $"v{v.Major}.{v.Minor}.{v.Build}";
    }

    public static string Diagnostics(string appVersion, string os, string architecture, string language, bool connected)
    {
        var sb = new StringBuilder();
        sb.Append("App: Monitor ").Append(Clean(appVersion)).Append(" (windows)\n");
        sb.Append("OS: ").Append(Clean(os)).Append(" (").Append(Clean(architecture)).Append(")\n");
        sb.Append("Language: ").Append(Clean(language)).Append('\n');
        sb.Append("Connected: ").Append(connected ? "yes" : "no");
        return sb.ToString();
    }

    public static string CurrentDiagnostics(bool connected) =>
        Diagnostics(AppVersion(), RuntimeInformation.OSDescription, RuntimeInformation.OSArchitecture.ToString(), AppI18n.CurrentLanguage, connected);

    public static string IssueUrl(string kind, string diagnostics)
    {
        var feature = kind == "feature";
        var title = feature ? "[Feature] " : "[Bug] ";
        var body = feature
            ? "### 想要的功能 / Feature\n\n\n### 使用场景 / Use case\n\n\n---\n" + diagnostics
            : "### 问题描述 / What happened\n\n\n### 复现步骤 / Steps to reproduce\n1. \n2. \n\n### 期望结果 / Expected\n\n\n---\n" + diagnostics;
        return $"{Issues}/new?labels={Uri.EscapeDataString(feature ? "enhancement" : "bug")}&title={Uri.EscapeDataString(title)}&body={Uri.EscapeDataString(body)}";
    }

    public static string MailtoUrl(string diagnostics) =>
        EmailAvailable
            ? $"mailto:{SupportEmail}?subject={Uri.EscapeDataString("Monitor Feedback")}&body={Uri.EscapeDataString("\n\n\n---\n" + diagnostics)}"
            : "";

    private static string Clean(string? value)
    {
        var trimmed = (value ?? "").Replace('\r', ' ').Replace('\n', ' ').Replace('\t', ' ').Trim();
        if (trimmed.Length == 0) return "unknown";
        return trimmed.Length > 64 ? trimmed[..64] : trimmed;
    }
}
