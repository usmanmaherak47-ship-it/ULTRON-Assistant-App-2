package com.sara.assistant.brain2

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin Planning & Dependency Engine.
 * Supports single-step requests, multi-step projects, DAG step dependencies,
 * priorities, retries, pause/resume/cancel, and clean JSON serialization.
 */
object PlanningEngine {

    fun createSingleStep(goal: String, toolHint: String = "", priority: Int = 2): StructuredPlan {
        val id = "task_${System.currentTimeMillis()}"
        return StructuredPlan(
            taskId = id,
            goal = goal.trim(),
            priority = priority,
            steps = mutableListOf(
                PlanNode(
                    stepId = "s1",
                    index = 1,
                    title = goal.trim().take(110),
                    toolHint = toolHint,
                    priority = priority
                )
            ),
            status = AgentState.PLANNING
        )
    }

    fun createMultiStep(
        goal: String,
        stepTitles: List<String>,
        priority: Int = 2,
        sequential: Boolean = true
    ): StructuredPlan {
        val id = "task_${System.currentTimeMillis()}"
        val nodes = ArrayList<PlanNode>()
        stepTitles.map { it.trim() }.filter { it.isNotEmpty() }.take(10).forEachIndexed { i, title ->
            val sid = "s${i + 1}"
            val deps = if (sequential && i > 0) listOf("s$i") else emptyList()
            nodes.add(PlanNode(stepId = sid, index = i + 1, title = title.take(120), dependsOn = deps, priority = priority))
        }
        if (nodes.isEmpty()) return createSingleStep(goal, priority = priority)
        return StructuredPlan(taskId = id, goal = goal.trim(), priority = priority, steps = nodes, status = AgentState.PLANNING)
    }

    /** Returns the highest-priority pending step whose dependencies are all COMPLETED. */
    fun nextReadyStep(plan: StructuredPlan): PlanNode? {
        val doneIds = plan.steps.filter { it.status == TaskStepStatus.COMPLETED }.map { it.stepId }.toSet()
        return plan.steps
            .filter { it.status == TaskStepStatus.PENDING && it.dependsOn.all { dep -> dep in doneIds } }
            .minWithOrNull(compareBy<PlanNode>({ it.priority }, { it.index }))
    }

    fun markRunning(plan: StructuredPlan, stepId: String, now: Long = System.currentTimeMillis()): Boolean {
        val node = plan.steps.firstOrNull { it.stepId == stepId } ?: return false
        node.status = TaskStepStatus.RUNNING
        node.startedAt = now
        plan.status = AgentState.EXECUTING
        plan.updatedAt = now
        return true
    }

    fun markCompleted(plan: StructuredPlan, stepId: String, result: String, now: Long = System.currentTimeMillis()): Boolean {
        val node = plan.steps.firstOrNull { it.stepId == stepId } ?: return false
        node.status = TaskStepStatus.COMPLETED
        node.result = result.take(500)
        node.completedAt = now
        plan.updatedAt = now
        if (plan.steps.all { it.status == TaskStepStatus.COMPLETED || it.status == TaskStepStatus.SKIPPED }) {
            plan.status = AgentState.COMPLETED
        }
        return true
    }

    /** Records a failure; schedules automatic retry if retryCount < maxRetries. Returns true if retrying. */
    fun markFailed(plan: StructuredPlan, stepId: String, error: String, now: Long = System.currentTimeMillis()): Boolean {
        val node = plan.steps.firstOrNull { it.stepId == stepId } ?: return false
        node.error = error.take(400)
        plan.updatedAt = now
        if (node.retryCount < node.maxRetries) {
            node.retryCount++
            node.status = TaskStepStatus.PENDING
            return true
        }
        node.status = TaskStepStatus.FAILED
        node.completedAt = now
        plan.status = AgentState.FAILED
        plan.error = error.take(400)
        return false
    }

    fun pause(plan: StructuredPlan, now: Long = System.currentTimeMillis()) {
        plan.status = AgentState.PAUSED
        plan.updatedAt = now
        plan.steps.filter { it.status == TaskStepStatus.RUNNING }.forEach { it.status = TaskStepStatus.PAUSED }
    }

    fun resume(plan: StructuredPlan, now: Long = System.currentTimeMillis()) {
        if (plan.status == AgentState.PAUSED) {
            plan.steps.filter { it.status == TaskStepStatus.PAUSED }.forEach { it.status = TaskStepStatus.PENDING }
            plan.status = AgentState.PLANNING
            plan.updatedAt = now
        }
    }

    fun cancel(plan: StructuredPlan, reason: String = "Cancelled by user", now: Long = System.currentTimeMillis()) {
        plan.status = AgentState.PAUSED
        plan.summary = reason
        plan.updatedAt = now
        plan.steps.filter { it.status == TaskStepStatus.RUNNING || it.status == TaskStepStatus.PENDING }
            .forEach { it.status = TaskStepStatus.SKIPPED }
    }

    fun hasDependencyCycle(plan: StructuredPlan): Boolean {
        val map = plan.steps.associateBy { it.stepId }
        val visiting = HashSet<String>()
        val visited = HashSet<String>()
        fun dfs(id: String): Boolean {
            if (id in visiting) return true
            if (id in visited) return false
            visiting.add(id)
            val node = map[id] ?: return false
            for (d in node.dependsOn) if (dfs(d)) return true
            visiting.remove(id)
            visited.add(id)
            return false
        }
        return plan.steps.any { dfs(it.stepId) }
    }

    fun progressText(plan: StructuredPlan): String {
        val done = plan.steps.count { it.status == TaskStepStatus.COMPLETED }
        return "$done/${plan.steps.size} steps complete"
    }

    /** Parses LLM JSON, fenced JSON, or numbered steps into a validated StructuredPlan. */
    fun parseLlmPlan(goal: String, raw: String?): StructuredPlan {
        val cleaned = raw.orEmpty().trim()
        val titles = ArrayList<String>()
        if (cleaned.isNotEmpty()) {
            var s = cleaned
            if (s.startsWith("```")) s = s.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val a = s.indexOf('{')
            val b = s.lastIndexOf('}')
            if (a >= 0 && b > a) {
                try {
                    val arr = JSONObject(s.substring(a, b + 1)).optJSONArray("steps")
                    if (arr != null) for (i in 0 until arr.length()) {
                        val t = arr.optString(i).trim()
                        if (t.isNotEmpty()) titles.add(t)
                    }
                } catch (_: Throwable) { }
            }
            if (titles.isEmpty()) {
                cleaned.lines()
                    .map { it.trim().replace(Regex("^(\\d+[.)]|[-*•])\\s*"), "").trim() }
                    .filter { it.length >= 4 && !it.startsWith("{") && !it.startsWith("}") }
                    .take(8)
                    .forEach { titles.add(it) }
            }
        }
        return if (titles.isEmpty()) {
            createMultiStep(goal, listOf("Understand goal & gather context", "Execute: ${goal.take(60)}", "Verify outcome"))
        } else {
            createMultiStep(goal, titles)
        }
    }

    fun toJson(plan: StructuredPlan): JSONObject {
        val sa = JSONArray()
        for (n in plan.steps) {
            sa.put(
                JSONObject()
                    .put("id", n.stepId)
                    .put("i", n.index)
                    .put("t", n.title)
                    .put("deps", JSONArray(n.dependsOn))
                    .put("tool", n.toolHint)
                    .put("p", n.priority)
                    .put("st", n.status.name)
                    .put("res", n.result)
                    .put("err", n.error)
                    .put("rc", n.retryCount)
                    .put("mr", n.maxRetries)
                    .put("sAt", n.startedAt)
                    .put("cAt", n.completedAt)
            )
        }
        return JSONObject()
            .put("taskId", plan.taskId)
            .put("goal", plan.goal)
            .put("priority", plan.priority)
            .put("status", plan.status.name)
            .put("createdAt", plan.createdAt)
            .put("updatedAt", plan.updatedAt)
            .put("summary", plan.summary)
            .put("error", plan.error)
            .put("steps", sa)
    }

    fun fromJson(o: JSONObject): StructuredPlan {
        val steps = mutableListOf<PlanNode>()
        val sa = o.optJSONArray("steps")
        if (sa != null) {
            for (i in 0 until sa.length()) {
                val no = sa.optJSONObject(i) ?: continue
                steps.add(
                    PlanNode(
                        stepId = no.optString("id", "s${i + 1}"),
                        index = no.optInt("i", i + 1),
                        title = no.optString("t"),
                        dependsOn = no.optJSONArray("deps")?.toStringList().orEmpty(),
                        toolHint = no.optString("tool"),
                        priority = no.optInt("p", 2),
                        status = try { TaskStepStatus.valueOf(no.optString("st", "PENDING")) } catch (_: Throwable) { TaskStepStatus.PENDING },
                        result = no.optString("res"),
                        error = no.optString("err"),
                        retryCount = no.optInt("rc", 0),
                        maxRetries = no.optInt("mr", 1),
                        startedAt = no.optLong("sAt"),
                        completedAt = no.optLong("cAt")
                    )
                )
            }
        }
        return StructuredPlan(
            taskId = o.optString("taskId"),
            goal = o.optString("goal"),
            priority = o.optInt("priority", 2),
            steps = steps,
            status = try { AgentState.valueOf(o.optString("status", "PLANNING")) } catch (_: Throwable) { AgentState.PLANNING },
            createdAt = o.optLong("createdAt"),
            updatedAt = o.optLong("updatedAt"),
            summary = o.optString("summary"),
            error = o.optString("error")
        )
    }
}
