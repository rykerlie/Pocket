package com.phoneuse.agent

import com.phoneuse.model.ToolSpec
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/*
 * The screen tools' specs. Their logic is ToolExecutor's own screen module (it shares the executor's screen
 * state); delegate is run by AgentLoop's helper and is offered only while that helper works.
 */

private val index = prop("integer", "Element number shown as [n] on the screen.")
private val coordX = prop("integer", "X pixel coordinate.")
private val coordY = prop("integer", "Y pixel coordinate.")

private val direction = enumProp("Direction of movement.", listOf("up", "down", "left", "right"))

private val batchActions = buildJsonObject {
    put("type", "array")
    put(
        "description",
        "Steps run in order. Allowed tools: tap, long_press, type_text, scroll, swipe, drag, spread_tap, pinch, zoom_in, zoom_out, rotate, two_finger_swipe, press_key, " +
            "open_app, open_uri, wait. Use rotate or two_finger_swipe only as the first step, with coordinates and no args.target. " +
            "A step that names an element uses args.index (on the screen you saw) or " +
            "args.target, the element's visible label (button text, tab name, field hint). target works on screens " +
            "you have not seen yet: the step waits up to 3 s for the label to appear, so one batch can run through " +
            "several screens. A step that pays, sends, deletes or changes a setting carries risk and effect in its " +
            "args like the single tool. Stops where a target never appears, an index is gone or a step fails, and " +
            "returns the screen there.",
    )
    putJsonObject("items") {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("tool") { put("type", "string") }
            putJsonObject("args") { put("type", "object") }
        }
        putJsonArray("required") {
            add(JsonPrimitive("tool"))
            add(JsonPrimitive("args"))
        }
    }
}

internal object ScreenToolSpecs {
    fun forTextOnly(): List<ToolSpec> = all.map { spec ->
        when (spec.name) {
            "tap" -> spec.copy(
                description = "Tap the element at the required index from the latest numbered screen read. OCR elements are tappable by index. Never provide coordinates.",
                parameters = schema(required = listOf("index"), props = mapOf("index" to index,
                    "user_authorized" to prop("boolean", "True only if the user explicitly asked for this send/post action.")) + RiskJudge.PROPS),
            )
            "long_press" -> spec.copy(
                description = "Long-press the element at the required index from the latest numbered screen read. OCR elements are tappable by index. Never provide coordinates.",
                parameters = schema(required = listOf("index"), props = mapOf("index" to index) + RiskJudge.PROPS),
            )
            "type_text" -> spec.copy(
                description = "Type text into the editable accessibility element at the required index from the latest screen read. Never provide coordinates.",
                parameters = schema(required = listOf("index", "text"), props = mapOf(
                    "index" to index,
                    "text" to prop("string", "Text to enter."),
                    "submit" to prop("boolean", "Press Enter/Search after typing."),
                    "user_authorized" to prop("boolean", "True if the user explicitly asked to send this text."),
                ) + RiskJudge.PROPS),
            )
            "scroll" -> spec.copy(
                description = "Scroll the required indexed scrollable element in the given direction. Never provide coordinates.",
                parameters = schema(required = listOf("index", "direction"), props = mapOf("index" to index, "direction" to direction)),
            )
            "get_screen" -> spec.copy(
                description = "Read the current screen as numbered accessibility and local OCR text. This is a text-only read; OCR elements are tappable by index. No screenshot is sent.",
                parameters = schema(),
            )
            else -> spec
        }
    }

    val all: List<ToolSpec> = listOf(
        ToolSpec(
            "analyze_canvas",
            "Capture the current screen and return generic visual/UI objects only, with normalized bounding boxes, generic descriptions, and text found. Never infer game-specific entities or hardcode semantics. The screenshot is attached for vision analysis; if query is given, answer only about this screenshot. Return {screen_width, screen_height, objects:[{bbox:[x1,y1,x2,y2],label,text}]}.",
            schema(props = mapOf("query" to prop("string", "Optional free-text question about the current screenshot."))),
        ),
        ToolSpec(
            "tap_and_verify",
            "Tap a point (x/y in display pixels) or bbox (normalized 0–1), compare screenshot and generic OCR/accessibility text before/after, and retry with small offsets up to retry times. expect: screen_changed, object_disappeared, text_decreased, or new_text_appeared:<text>. Reports success, attempts and before_texts/after_texts; caller determines meaning. For object_disappeared, success means a generic pixel change in the target region, not semantic object recognition; caller interprets the difference.",
            schema(required = listOf("target", "expect"), props = mapOf(
                "target" to obj("x" to coordX, "y" to coordY, "bbox" to arr(prop("number", "Normalized coordinate from 0 to 1."), "Normalized [x1,y1,x2,y2] bounds.")),
                "expect" to prop("string", "screen_changed | object_disappeared | text_decreased | new_text_appeared:<text>"),
                "retry" to prop("integer", "Maximum retries after initial attempt (default 3)."),
                "delay_ms" to prop("integer", "Wait after each tap before checking (default 500)."),
            ) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "tap",
            "Tap an element by index, or a point by x and y. Set user_authorized only if the user explicitly asked for this send/post action.",
            schema(
                props = mapOf(
                    "index" to index, "x" to coordX, "y" to coordY,
                    "user_authorized" to prop("boolean", "True if the user explicitly asked for this send/post action."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "long_press",
            "Long-press an element by index, or a point by x and y.",
            schema(props = mapOf("index" to index, "x" to coordX, "y" to coordY) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "type_text",
            "Type text into an editable element. Set submit to press the keyboard action key afterwards.",
            schema(
                required = listOf("index", "text"),
                props = mapOf(
                    "index" to index,
                    "text" to prop("string", "Text to enter."),
                    "submit" to prop("boolean", "Press Enter/Search after typing."),
                    "user_authorized" to prop("boolean", "True if the user explicitly asked to send this text."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "scroll",
            "Scroll a scrollable element by index, or the screen center if no index is given.",
            schema(required = listOf("direction"), props = mapOf("index" to index, "direction" to direction)),
        ),
        ToolSpec(
            "swipe",
            "Swipe between two points, or swipe a game/canvas in a direction. For a directional swipe use direction " +
                "(up/down/left/right), optionally x/y for the start point and distance_px; defaults to the screen center " +
                "and one third of the shorter screen side. Otherwise provide all x1/y1/x2/y2 coordinates. Start away " +
                "from screen edges to avoid system back/home gestures. Prefer scroll for lists.",
            schema(
                props = mapOf(
                    "x1" to coordX, "y1" to coordY,
                    "x2" to coordX, "y2" to coordY,
                    "direction" to direction,
                    "x" to prop("integer", "Optional starting X for a directional swipe; defaults to screen center."),
                    "y" to prop("integer", "Optional starting Y for a directional swipe; defaults to screen center."),
                    "distance_px" to prop("integer", "Directional swipe length in pixels (default one third of the shorter screen side)."),
                    "duration_ms" to prop("integer", "Swipe duration in milliseconds (default 300)."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "drag",
            "Drag once along a continuous path of points in order. count is ignored; this always performs one touch down, move along the path, then lift.",
            schema(required = listOf("points"), props = mapOf(
                "points" to arr(obj("x" to coordX, "y" to coordY, required = listOf("x", "y")), "Ordered path waypoints."),
                "count" to prop("integer", "Ignored; drag always happens once."),
                "duration_ms" to prop("integer", "Gesture duration in milliseconds (default 500)."),
            ) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "spread_tap",
            "Tap along a polyline. With count, distribute that many taps evenly across its full length; without count, tap each waypoint once. delay_ms separates taps. Reports valid/invalid tap counts when verify is true.",
            schema(required = listOf("points"), props = mapOf(
                "points" to arr(obj("x" to coordX, "y" to coordY, required = listOf("x", "y")), "Ordered path waypoints."),
                "count" to prop("integer", "Optional total number of taps distributed evenly along the full path."),
                "delay_ms" to prop("integer", "Milliseconds between taps (default 100)."),
                "verify" to prop("boolean", "Report counts of successful and failed tap dispatches."),
            ) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "zoom_in",
            "Zoom in with two fingers moving apart in opposite directions, centered at x,y.",
            schema(required = listOf("x", "y"), props = mapOf("x" to coordX, "y" to coordY) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "zoom_out",
            "Zoom out with two fingers moving toward the middle from opposite directions, centered at x,y.",
            schema(required = listOf("x", "y"), props = mapOf("x" to coordX, "y" to coordY) + RiskJudge.PROPS),
        ),
        ToolSpec(
            "pinch",
            "Two-finger pinch centered on a point: zoom in (fingers spread) or out (fingers close) on a map, photo, " +
                "document or game board. Repeat it to zoom further.",
            schema(
                required = listOf("x", "y", "zoom"),
                props = mapOf(
                    "x" to coordX, "y" to coordY,
                    "zoom" to enumProp("in makes things bigger, out smaller.", listOf("in", "out")),
                ),
            ),
        ),
        ToolSpec(
            "rotate",
            "Turn a selected sticker or a map by twisting two fingers around (x, y). They start to the left and right of the pivot. " +
                "Choose a smaller spread_px to fit both fingers on a narrow target. Near an edge the pivot or spread may change. " +
                "The result reports the actual pivot and finger starts. Check the resulting screen before adjusting.",
            schema(
                required = listOf("x", "y", "direction", "degrees"),
                props = mapOf(
                    "x" to coordX, "y" to coordY,
                    "direction" to enumProp("Turn as viewed on screen.", listOf("clockwise", "counterclockwise")),
                    "degrees" to prop("integer", "Amount of rotation, from 1 to 180 degrees."),
                    "spread_px" to prop("integer", "Optional positive distance between finger starts in pixels. Defaults to about a third of the short screen side, also the maximum. Fitted to even pixels (minimum 2)."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "two_finger_swipe",
            "Move two fingers side by side in the same direction, keeping their spacing. The midpoint travels from (x1, y1) to (x2, y2). " +
                "Use it to pan a drawing canvas or tilt a 3D map when the app supports it. " +
                "Aim away from edges because both contacts can shift inward. Check the resulting screen.",
            schema(
                required = listOf("x1", "y1", "x2", "y2"),
                props = mapOf(
                    "x1" to coordX, "y1" to coordY, "x2" to coordX, "y2" to coordY,
                    "duration_ms" to prop("integer", "Duration in milliseconds, from 1 to 10000 (default 300)."),
                ) + RiskJudge.PROPS,
            ),
        ),
        ToolSpec(
            "press_key",
            "Press a system key.",
            schema(
                required = listOf("key"),
                props = mapOf(
                    "key" to enumProp(
                        "System key.",
                        listOf("back", "home", "recents", "notifications", "quick_settings"),
                    ),
                ),
            ),
        ),
        ToolSpec(
            "open_app",
            "Open an app by package name, or by a part of its label.",
            schema(
                props = mapOf(
                    "package" to prop("string", "Package name."),
                    "name" to prop("string", "App label or part of it."),
                    "fresh" to prop("boolean", "Start the app over at its start screen instead of where it was last left."),
                ),
            ),
        ),
        ToolSpec(
            "open_uri",
            "Open a URI: a web or app link (https:, tel:, geo:, ...), an intent: deep link " +
                "(intent://...#Intent;...;end), or a bare Settings action such as android.settings.DISPLAY_SETTINGS.",
            schema(
                required = listOf("uri"),
                props = mapOf("uri" to prop("string", "URI, intent: URI, or android.settings.* action name.")),
            ),

        ),
        ToolSpec(
            "list_apps",
            "List installed apps, optionally filtered by label or package.",
            schema(props = mapOf("query" to prop("string", "Case-insensitive filter."))),
        ),
        ToolSpec(
            "screenshot",
            "Capture a screenshot together with the current screen elements.",
            schema(),
        ),
        ToolSpec(
            "wait",
            "Wait before looking at the screen again.",
            schema(required = listOf("ms"), props = mapOf("ms" to prop("integer", "Milliseconds, at most 5000."))),
        ),
        ToolSpec(
            "batch",
            "Run several steps, across several screens, in one call. Every call you save is seconds saved.",
            schema(required = listOf("actions"), props = mapOf("actions" to batchActions)),
        ),
        ToolSpec(
            "delegate",
            "Hand one mechanical, bounded piece of work in the open app to a fast helper model, e.g. scroll the " +
                "whole result list and collect each item's name and price, page through reviews, or repeat a tap. " +
                "The helper acts through the same safety checks, reports back with the screen it ended on, and you " +
                "keep every decision: what to pick, what to answer. Do not delegate judgement, sending or paying.",
            schema(
                required = listOf("task"),
                props = mapOf(
                    "task" to prop("string", "Exactly what to do and what to collect, in one or two sentences."),
                    "done_when" to prop("string", "When to stop, e.g. 'the list ends' or '30 items collected'."),
                    "max_steps" to prop("integer", "Helper model calls allowed (default 15, at most 30)."),
                ),
            ),
        ),
        ToolSpec(
            "get_screen",
            "Look at the phone's current screen (element tree). In Text only mode the app locally OCRs the screen and returns recognized text without sending the screenshot. Set grid=true to add an adaptive labeled grid to the screenshot when a target has no usable accessibility element.",
            schema(props = mapOf(
                "screenshot" to prop("boolean", "Also capture a screenshot."),
                "grid" to prop("boolean", "Include the labeled adaptive grid in the returned screenshot."),
            )),
        ),
        ToolSpec(
            "refine_grid",
            "Subdivide one cell of the latest grid screenshot into a 3 by 3 A–C / 1–3 grid. Use this when the target is smaller than a cell. The returned grid_id replaces the old one; refine again as needed, then tap_grid.",
            schema(required = listOf("grid_id", "cell"), props = mapOf(
                "grid_id" to prop("string", "The latest grid_id returned by get_screen or refine_grid."),
                "cell" to prop("string", "Cell label from that grid, such as B4."),
            )),
        ),
        ToolSpec(
            "tap_grid",
            "Tap the center of one cell from the latest grid screenshot. The grid_id must match the most recent get_screen/refine_grid result. The normal tap safety check and confirmation policy still apply.",
            schema(required = listOf("grid_id", "cell"), props = mapOf(
                "grid_id" to prop("string", "The latest grid_id returned by get_screen or refine_grid."),
                "cell" to prop("string", "Cell label from that grid, such as A1."),
            ) + RiskJudge.PROPS),
        ),
    )
}
