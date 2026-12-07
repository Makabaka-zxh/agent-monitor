package com.agentmonitor.live;

import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Offline unit tests for Project-Centric Workbench aggregation and priority ordering. */
public final class NativeProjectGroupModelTest {
    private static int checks;

    private static void check(boolean ok, String label) {
        checks++;
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        String pidAlpha = "111111111111111111111111";
        String pidBeta = "222222222222222222222222";

        JSONObject dev = new JSONObject()
                .put("id", "dev-1")
                .put("name", "Studio PC")
                .put("online", Boolean.TRUE)
                .put("projects", new JSONArray()
                        .put(new JSONObject().put("id", pidAlpha).put("name", "alpha-web"))
                        .put(new JSONObject().put("id", pidBeta).put("name", "beta-core")))
                .put("preview_hosts", new JSONArray().put("192.168.1.50"))
                .put("dev_ports", new JSONArray()
                        .put(new JSONObject()
                                .put("port", Integer.valueOf(5173))
                                .put("bind_scope", "network")
                                .put("process", "vite")
                                .put("project_id", pidAlpha)));

        JSONArray tasks = new JSONArray()
                .put(new JSONObject()
                        .put("id", "dev-1:codex:1")
                        .put("device_id", "dev-1")
                        .put("tool", "codex")
                        .put("title", "Completed beta task")
                        .put("status", "completed")
                        .put("project", "workspace/beta-core")
                        .put("updated_at", "2026-12-07T11:50:00Z"))
                .put(new JSONObject()
                        .put("id", "dev-1:claude:2")
                        .put("device_id", "dev-1")
                        .put("tool", "claude")
                        .put("title", "Running alpha build")
                        .put("status", "running")
                        .put("project", "alpha-web")
                        .put("updated_at", "2026-12-07T11:40:00Z"))
                .put(new JSONObject()
                        .put("id", "dev-1:antigravity:3")
                        .put("device_id", "dev-1")
                        .put("tool", "antigravity")
                        .put("title", "Approval needed on alpha")
                        .put("status", "running")
                        .put("pending_interaction_kind", "approval")
                        .put("project", "C:\\code\\alpha-web")
                        .put("updated_at", "2026-12-07T11:35:00Z"));

        List<NativeProjectGroupModel.ProjectGroup> groups =
                NativeProjectGroupModel.group(tasks, new JSONArray().put(dev), false);

        check(groups.size() == 2, "two distinct projects aggregated across mixed path styles");
        NativeProjectGroupModel.ProjectGroup first = groups.get(0);
        check("alpha-web".equals(first.projectName), "waiting/running project ranked above newer idle project");
        check(pidAlpha.equals(first.projectId), "verified 24-hex project ID matched for 1-tap new task");
        check(first.totalCount == 2, "alpha-web aggregates 2 sessions");
        check(first.waitingCount == 1 && first.runningCount == 1, "pending_interaction_kind counted as waiting");
        check(first.tools.size() == 2 && first.tools.contains("claude") && first.tools.contains("antigravity"), "distinct tools recorded");
        check(first.devPreviews.size() == 1 && first.devPreviews.get(0).port == 5173, "project-bound dev preview port attached to mother card");
        check("dev-1:antigravity:3".equals(first.tasks.get(0).optString("id")), "waiting child session sorted first inside project card");

        NativeProjectGroupModel.ProjectGroup second = groups.get(1);
        check("beta-core".equals(second.projectName) && pidBeta.equals(second.projectId), "second project normalized from workspace/beta-core");

        System.out.println("NativeProjectGroupModelTest: " + checks + " checks passed");
    }
}
