package com.agentmonitor.live;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Pure read-only aggregation of filtered workbench sessions into Project Mother Cards.
 * Summarizes active/waiting/error counts, distinct tools, and dev server preview ports per project.
 */
public final class NativeProjectGroupModel {
    private static final String[] TOOL_ORDER = {"claude", "codex", "antigravity"};

    private NativeProjectGroupModel() { }

    public static final class ProjectGroup {
        public final String key;
        public final String projectName;
        public final String projectId;
        public final String deviceId;
        public final String deviceName;
        public final boolean deviceOnline;
        public final int totalCount;
        public final int runningCount;
        public final int waitingCount;
        public final int errorCount;
        public final String latestUpdatedAt;
        public final List<String> tools;
        public final List<NativeDevPreviewPolicy.PreviewItem> devPreviews;
        public final List<JSONObject> tasks;

        ProjectGroup(
                String key,
                String projectName,
                String projectId,
                String deviceId,
                String deviceName,
                boolean deviceOnline,
                int totalCount,
                int runningCount,
                int waitingCount,
                int errorCount,
                String latestUpdatedAt,
                List<String> tools,
                List<NativeDevPreviewPolicy.PreviewItem> devPreviews,
                List<JSONObject> tasks) {
            this.key = key;
            this.projectName = projectName;
            this.projectId = projectId;
            this.deviceId = deviceId;
            this.deviceName = deviceName;
            this.deviceOnline = deviceOnline;
            this.totalCount = totalCount;
            this.runningCount = runningCount;
            this.waitingCount = waitingCount;
            this.errorCount = errorCount;
            this.latestUpdatedAt = latestUpdatedAt;
            this.tools = Collections.unmodifiableList(tools);
            this.devPreviews = Collections.unmodifiableList(devPreviews);
            this.tasks = Collections.unmodifiableList(tasks);
        }
    }

    private static final class Builder {
        final String key;
        final String projectName;
        String projectId;
        final String deviceId;
        final String deviceName;
        final boolean deviceOnline;
        final JSONObject deviceJson;
        int runningCount;
        int waitingCount;
        int errorCount;
        String latestUpdatedAt = "";
        final List<String> seenTools = new ArrayList<>();
        final List<JSONObject> tasks = new ArrayList<>();

        Builder(String key, String projectName, String projectId, String deviceId,
                String deviceName, boolean deviceOnline, JSONObject deviceJson) {
            this.key = key;
            this.projectName = projectName;
            this.projectId = projectId;
            this.deviceId = deviceId;
            this.deviceName = deviceName;
            this.deviceOnline = deviceOnline;
            this.deviceJson = deviceJson;
        }
    }

    public static String shortProjectLabel(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        String norm = trimmed.replace('\\', '/');
        while (norm.endsWith("/") && norm.length() > 1) {
            norm = norm.substring(0, norm.length() - 1);
        }
        int slash = norm.lastIndexOf('/');
        String leaf = slash >= 0 && slash + 1 < norm.length() ? norm.substring(slash + 1).trim() : norm;
        if (leaf.isEmpty() || ".".equals(leaf) || "..".equals(leaf) || leaf.matches("[A-Za-z]:")) {
            return "";
        }
        return leaf.length() > 64 ? leaf.substring(0, 64) : leaf;
    }

    private static String matchVerifiedProjectId(JSONObject device, String taskProjectId, String shortName) {
        if (device == null) return "";
        JSONArray projects = device.optJSONArray("projects");
        if (projects == null || projects.length() == 0) return "";
        if (taskProjectId != null && taskProjectId.matches("[0-9a-f]{24}")) {
            for (int i = 0; i < projects.length(); i++) {
                JSONObject p = projects.optJSONObject(i);
                if (p != null && taskProjectId.equals(p.optString("id", ""))) {
                    return taskProjectId;
                }
            }
        }
        if (shortName == null || shortName.isEmpty()) return "";
        String targetLower = shortName.toLowerCase(Locale.ROOT);
        for (int i = 0; i < projects.length(); i++) {
            JSONObject p = projects.optJSONObject(i);
            if (p == null) continue;
            String pid = p.optString("id", "");
            if (!pid.matches("[0-9a-f]{24}")) continue;
            String pShort = shortProjectLabel(p.optString("name", ""));
            if (targetLower.equals(pShort.toLowerCase(Locale.ROOT))) {
                return pid;
            }
        }
        return "";
    }

    public static List<ProjectGroup> group(JSONArray selectedTasks, JSONArray devices, boolean stale) {
        if (selectedTasks == null || selectedTasks.length() == 0) {
            return Collections.emptyList();
        }
        Map<String, JSONObject> computers = new HashMap<>();
        if (devices != null) {
            for (int i = 0; i < devices.length(); i++) {
                JSONObject dev = devices.optJSONObject(i);
                if (dev != null && !computers.containsKey(dev.optString("id"))) {
                    computers.put(dev.optString("id"), dev);
                }
            }
        }

        Map<String, Builder> groups = new LinkedHashMap<>();
        for (int i = 0; i < selectedTasks.length(); i++) {
            JSONObject task = selectedTasks.optJSONObject(i);
            if (task == null) continue;
            String devId = task.optString("device_id", "");
            JSONObject dev = computers.get(devId);
            boolean online = !stale && dev != null && dev.optBoolean("online");
            String devName = dev == null ? "未知电脑" : dev.optString("name", "电脑");
            if (devName.trim().isEmpty()) devName = "电脑";

            String shortProj = shortProjectLabel(task.optString("project", ""));
            String taskPid = task.optString("project_id", "");
            String verifiedPid = matchVerifiedProjectId(dev, taskPid, shortProj);
            if (shortProj.isEmpty() && !verifiedPid.isEmpty() && dev != null) {
                JSONArray devProjs = dev.optJSONArray("projects");
                for (int j = 0; devProjs != null && j < devProjs.length(); j++) {
                    JSONObject p = devProjs.optJSONObject(j);
                    if (p != null && verifiedPid.equals(p.optString("id", ""))) {
                        shortProj = shortProjectLabel(p.optString("name", ""));
                        break;
                    }
                }
            }

            String groupKey = shortProj.isEmpty()
                    ? (devId + ":__unassigned__")
                    : (devId + ":" + shortProj.toLowerCase(Locale.ROOT));
            String displayProj = shortProj.isEmpty() ? "未归类目录" : shortProj;

            Builder b = groups.get(groupKey);
            if (b == null) {
                b = new Builder(groupKey, displayProj, verifiedPid, devId, devName, online, dev);
                groups.put(groupKey, b);
            } else if (b.projectId.isEmpty() && !verifiedPid.isEmpty()) {
                b.projectId = verifiedPid;
            }

            String effectiveStatus = online ? task.optString("status", "unknown") : "unknown";
            if (online && !NativeListPresentation.pendingKind(task).isEmpty()) {
                effectiveStatus = "waiting";
            }
            if ("waiting".equals(effectiveStatus)) b.waitingCount++;
            else if ("running".equals(effectiveStatus)) b.runningCount++;
            else if ("error".equals(effectiveStatus)) b.errorCount++;

            String tool = task.optString("tool", "");
            if (!tool.isEmpty() && !b.seenTools.contains(tool)) {
                b.seenTools.add(tool);
            }
            String updated = task.optString("updated_at", "");
            if (updated.compareTo(b.latestUpdatedAt) > 0) {
                b.latestUpdatedAt = updated;
            }
            b.tasks.add(task);
        }

        List<ProjectGroup> out = new ArrayList<>(groups.size());
        for (Builder b : groups.values()) {
            List<String> orderedTools = new ArrayList<>();
            for (String t : TOOL_ORDER) {
                if (b.seenTools.contains(t)) orderedTools.add(t);
            }
            for (String extra : b.seenTools) {
                if (!orderedTools.contains(extra)) orderedTools.add(extra);
            }

            final boolean devOnline = b.deviceOnline;
            Collections.sort(b.tasks, new Comparator<JSONObject>() {
                @Override
                public int compare(JSONObject a, JSONObject bTask) {
                    int pa = taskPriority(a, devOnline);
                    int pb = taskPriority(bTask, devOnline);
                    if (pa != pb) return Integer.compare(pa, pb);
                    return bTask.optString("updated_at", "").compareTo(a.optString("updated_at", ""));
                }
            });

            List<NativeDevPreviewPolicy.PreviewItem> previews = Collections.emptyList();
            if (b.deviceOnline && b.deviceJson != null && !b.tasks.isEmpty()) {
                JSONObject probe = new JSONObject();
                try {
                    if (!b.projectId.isEmpty()) probe.put("project_id", b.projectId);
                    probe.put("project", b.projectName);
                } catch (Exception ignored) { }
                previews = NativeDevPreviewPolicy.itemsFor(probe, b.deviceJson, stale);
            }

            out.add(new ProjectGroup(
                    b.key,
                    b.projectName,
                    b.projectId,
                    b.deviceId,
                    b.deviceName,
                    b.deviceOnline,
                    b.tasks.size(),
                    b.runningCount,
                    b.waitingCount,
                    b.errorCount,
                    b.latestUpdatedAt,
                    orderedTools,
                    previews,
                    b.tasks));
        }

        Collections.sort(out, new Comparator<ProjectGroup>() {
            @Override
            public int compare(ProjectGroup a, ProjectGroup b) {
                if ((a.waitingCount > 0) != (b.waitingCount > 0)) {
                    return a.waitingCount > 0 ? -1 : 1;
                }
                if (a.waitingCount != b.waitingCount) {
                    return Integer.compare(b.waitingCount, a.waitingCount);
                }
                int aActive = a.runningCount + a.errorCount;
                int bActive = b.runningCount + b.errorCount;
                if ((aActive > 0) != (bActive > 0)) {
                    return aActive > 0 ? -1 : 1;
                }
                return b.latestUpdatedAt.compareTo(a.latestUpdatedAt);
            }
        });
        return out;
    }

    private static int taskPriority(JSONObject task, boolean online) {
        if (!online) return 4;
        if (!NativeListPresentation.pendingKind(task).isEmpty()) return 0;
        String status = task.optString("status", "");
        if ("waiting".equals(status)) return 0;
        if ("running".equals(status)) return 1;
        if ("error".equals(status)) return 2;
        return 3;
    }
}
