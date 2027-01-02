package com.phoneuse.connectors

import com.phoneuse.i18n.tr
import com.phoneuse.agent.ToolResult
import com.phoneuse.agent.UserGate
import com.phoneuse.cards.DraftCard
import com.phoneuse.mcp.McpClient
import com.phoneuse.mcp.TooLargeException
import com.phoneuse.mcp.callCancellable
import com.phoneuse.mcp.readCapped
import com.phoneuse.mcp.readPrefix
import com.phoneuse.model.ToolSpec
import com.phoneuse.risk.RiskCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64

/**
 * The Google connector's tools: Gmail read/draft/send and Google Drive search/read/folder/move/upload.
 * gmail_draft only saves a draft (and shows the draft card); gmail_send always asks SEND first and then sends via
 * drafts.send, reusing the draft gmail_draft made for the same mail.
 */
class GoogleTools(private val api: GoogleApi) {
    /** Drafts this process created, by (to, subject, body), so [send] sends that same draft. */
    private val drafts = LinkedHashMap<Triple<String, String, String>, String>()

    val specs: List<ToolSpec> = listOf(
        spec(
            "gmail_search",
            "Search the user's Gmail (connected Google account). q uses Gmail search syntax, e.g. \"from:kim newer_than:7d\", " +
                "\"is:unread\", \"subject:견적\". Returns up to 10 mails: id, from, subject, date, snippet.",
            "q" to "Gmail search query.",
        ),
        spec("gmail_read", "Read one Gmail message (from gmail_search) as text.", "id" to "Message id."),
        spec(
            "gmail_draft",
            "Save an email draft in the user's Gmail and show it as a draft card. Does not send. " +
                "Use it when the user wants to write or reply to an email.",
            "to" to "Recipient email address(es), comma separated.",
            "subject" to "Subject.",
            "body" to "Plain-text body.",
        ),
        spec(
            "gmail_send",
            "Send an email from the user's Gmail. The app always asks the user to confirm first. Use it when the user " +
                "asks to send (for example after a draft card's 보내기); pass the same to, subject and body as the draft.",
            "to" to "Recipient email address(es), comma separated.",
            "subject" to "Subject.",
            "body" to "Plain-text body.",
        ),
        spec(
            "drive_search",
            "Search the user's Google Drive by file content and name. Returns up to 10 files: id, name, type, modified.",
            "q" to "Words to look for.",
        ),
        spec("drive_read_text", "Read a Google Drive file (from drive_search) as text: Docs, Sheets (CSV), Slides and text files.", "id" to "File id."),
        spec("drive_list_folder", "List files and folders inside a Google Drive folder (or the Drive root).", "folder_id" to "Optional folder id; omit for root.", "limit" to "Maximum results (up to 1000)."),
        spec("drive_list_trash", "List files currently in Google Drive trash so they can be restored.", "limit" to "Maximum results (up to 1000)."),
        spec("drive_create_folder", "Create a folder in Google Drive. Requires user confirmation.", "name" to "New folder name.", "parent_id" to "Optional parent folder id."),
        spec("drive_rename_file", "Rename a Google Drive file or folder. Requires user confirmation.", "id" to "Drive file id.", "name" to "New name."),
        spec("drive_copy_file", "Make a copy of a Google Drive file. Requires user confirmation.", "id" to "Drive file id.", "name" to "Optional copy name.", "parent_id" to "Optional destination folder id."),
        spec("drive_trash_file", "Move a Google Drive file to Drive trash (recoverable, not permanently deleted). Requires confirmation.", "id" to "Drive file id."),
        spec("drive_restore_file", "Restore a trashed Google Drive file. Requires confirmation.", "id" to "Drive file id."),
        spec("drive_move_file", "Move a Google Drive file into another folder. Requires user confirmation.", "id" to "File id from Drive search.", "parent_id" to "Destination folder id."),
        spec("drive_upload_phone_file", "Upload one readable file from /storage/emulated/0 to Drive. Requires user confirmation.", "path" to "Absolute phone file path under /storage/emulated/0.", "parent_id" to "Optional destination folder id."),
        spec("drive_download_file", "Download a Drive file to the phone Downloads folder (Google Docs/Sheets/Slides export as PDF). Requires confirmation; does not overwrite existing files.", "id" to "Drive file id.", "name" to "Optional local filename."),
    )

    val names: Set<String> = specs.mapTo(HashSet()) { it.name }

    suspend fun call(name: String, args: JsonObject, gate: UserGate): ToolResult = try {
        when (name) {
            "gmail_search" -> {
                val found = api.searchMail(args.need("q"))
                ok(if (found.isEmpty()) "메일 없음" else found.joinToString("\n") { "[${it.id}] ${it.date} · ${it.from} · ${it.subject} — ${it.snippet}" })
            }
            "gmail_read" -> {
                val m = api.readMail(args.need("id"))
                ok(GoogleApi.truncateText("From: ${m.from}\nTo: ${m.to}\nDate: ${m.date}\nSubject: ${m.subject}\n\n${m.body}"))
            }
            "gmail_draft" -> draft(args.need("to"), args.str("subject").orEmpty(), args.need("body"))
            "gmail_send" -> send(args.need("to"), args.str("subject").orEmpty(), args.need("body"), gate)
            "drive_search" -> {
                val files = api.searchDrive(args.need("q"))
                ok(if (files.isEmpty()) "파일 없음" else files.joinToString("\n") { "[${it.id}] ${it.name} (${it.mimeType.substringAfterLast('.')}${it.modified?.let { m -> ", $m" }.orEmpty()})" })
            }
            "drive_read_text" -> {
                val (fileName, text) = api.readDriveText(args.need("id")) ?: return fail("텍스트로 읽을 수 없는 파일이에요")
                ok("# $fileName\n$text")
            }
            "drive_list_trash" -> {
                val limit = (args["limit"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 100
                val files = api.listDrive(max = limit, includeTrash = true)
                ok(if (files.isEmpty()) "Google Drive trash is empty" else files.joinToString("\n") { "[${it.id}] ${it.name} · ${it.mimeType} · ${it.modified.orEmpty()}" })
            }
            "drive_list_folder" -> {
                val folderId = args.str("folder_id")
                val limit = (args["limit"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 100
                val files = api.listDrive(folderId, limit)
                ok(if (files.isEmpty()) "Folder is empty" else files.joinToString("\n") { "[${it.id}] ${it.name}${if (it.mimeType == "application/vnd.google-apps.folder") "/" else ""} · ${it.mimeType} · ${it.modified.orEmpty()}" })
            }
            "drive_create_folder" -> {
                val name = args.need("name")
                val parent = args.str("parent_id")
                if (!gate.confirm(RiskCategory.CHANGE, "Create Drive folder: $name${parent?.let { " in $it" }.orEmpty()}")) return cancelled()
                val folder = api.createDriveFolder(name, parent)
                ok("Created Drive folder ${folder.name} [${folder.id}]")
            }
            "drive_move_file" -> {
                val id = args.need("id")
                val parent = args.need("parent_id")
                if (!gate.confirm(RiskCategory.CHANGE, "Move Drive file $id to folder $parent")) return cancelled()
                val moved = api.moveDriveFile(id, parent)
                ok("Moved Drive file ${moved.name} [${moved.id}]")
            }
            "drive_rename_file" -> {
                val id = args.need("id")
                val newName = args.need("name")
                if (!gate.confirm(RiskCategory.CHANGE, "Rename Drive item $id to $newName")) return cancelled()
                val renamed = api.renameDriveFile(id, newName)
                ok("Renamed Drive item to ${renamed.name} [${renamed.id}]")
            }
            "drive_copy_file" -> {
                val id = args.need("id")
                val name = args.str("name")
                val parent = args.str("parent_id")
                if (!gate.confirm(RiskCategory.CHANGE, "Copy Drive file $id${name?.let { " as $it" }.orEmpty()}${parent?.let { " to folder $it" }.orEmpty()}")) return cancelled()
                val copied = api.copyDriveFile(id, name, parent)
                ok("Copied Drive file as ${copied.name} [${copied.id}]")
            }
            "drive_trash_file", "drive_restore_file" -> {
                val id = args.need("id")
                val trash = name == "drive_trash_file"
                val verb = if (trash) "Move to Drive trash" else "Restore from Drive trash"
                if (!gate.confirm(if (trash) RiskCategory.DELETE else RiskCategory.CHANGE, "$verb: $id")) return cancelled()
                val changed = api.setDriveTrashed(id, trash)
                ok("${if (trash) "Moved to Drive trash" else "Restored from Drive trash"}: ${changed.name} [${changed.id}]")
            }
            "drive_download_file" -> {
                val id = args.need("id")
                val requestedName = args.str("name")?.trim()?.takeIf { it.isNotBlank() }
                val dir = java.io.File("/storage/emulated/0/Download").canonicalFile
                require(dir.path.startsWith("/storage/emulated/0/")) { "invalid Downloads folder" }
                require(dir.isDirectory || dir.mkdirs()) { "phone Downloads folder is unavailable" }
                val baseName = (requestedName ?: "drive-download-$id").replace('/', '_').replace('\\', '_').take(180)
                var target = java.io.File(dir, baseName)
                var suffix = 2
                while (target.exists()) {
                    val dot = baseName.lastIndexOf('.')
                    target = if (dot > 0) java.io.File(dir, "${baseName.substring(0, dot)} ($suffix)${baseName.substring(dot)}")
                    else java.io.File(dir, "$baseName ($suffix)")
                    suffix++
                }
                if (!gate.confirm(RiskCategory.SEND, "Download Drive file $id to phone Downloads as ${target.name}")) return cancelled()
                val finalName = api.downloadDriveFile(id, target)
                if (requestedName == null && finalName != target.name) {
                    val adjusted = java.io.File(dir, finalName)
                    if (!adjusted.exists()) target.renameTo(adjusted)
                    ok("Downloaded to /storage/emulated/0/Download/${if (adjusted.exists()) adjusted.name else target.name}")
                } else ok("Downloaded to /storage/emulated/0/Download/${target.name}")
            }
            "drive_upload_phone_file" -> {
                val path = args.need("path")
                val root = java.io.File("/storage/emulated/0").canonicalFile
                val file = java.io.File(path).canonicalFile
                require(file.toPath().startsWith(root.toPath()) && file != root) { "path must be inside /storage/emulated/0" }
                require(file.isFile && file.canRead()) { "phone file is not readable" }
                val parent = args.str("parent_id")
                if (!gate.confirm(RiskCategory.SEND, "Upload phone file ${file.name} (${file.length()} bytes) to Google Drive${parent?.let { " folder $it" }.orEmpty()}")) return cancelled()
                val uploaded = api.uploadPhoneFile(file, parent)
                ok("Uploaded ${uploaded.name} to Google Drive [${uploaded.id}]")
            }
            else -> fail("unknown tool $name")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalArgumentException) {
        fail("invalid arguments: ${e.message}")
    } catch (e: Exception) {
        fail(e.message ?: e.toString())
    }

    private suspend fun draft(to: String, subject: String, body: String): ToolResult {
        val id = api.createDraft(to, subject, body)
        synchronized(drafts) {
            drafts[Triple(to, subject, body)] = id
            while (drafts.size > MAX_DRAFTS) drafts.remove(drafts.keys.first())
        }
        return ToolResult(
            "OK: Gmail에 초안을 저장했어요 (draft_id $id). 초안 카드를 보여줬어요. 보내려면 사용자가 원할 때 gmail_send를 같은 내용으로 호출하세요.",
            null, null, null,
            card = DraftCard("email", to, subject.ifBlank { null }, body)
        )
    }

    private suspend fun send(to: String, subject: String, body: String, gate: UserGate): ToolResult {
        // The whole body: the user approves exactly what is sent (an injected mail could hide a payload past a cut).
        val flat = body.replace(Regex("\\s+"), " ").trim()
        val preview = if (flat.length <= BODY_PREVIEW_CHARS) {
            flat
        } else {
            flat.take(BODY_PREVIEW_CHARS) + tr("… (${flat.length - BODY_PREVIEW_CHARS} more characters)", "… (${flat.length - BODY_PREVIEW_CHARS}자 더 있음)")
        }
        if (!gate.confirm(RiskCategory.SEND, tr("Send mail: $to · \"${subject.take(PREVIEW_CHARS)}\" — \"$preview\"", "메일 보내기: $to · \"${subject.take(PREVIEW_CHARS)}\" — \"$preview\""))) {
            return ToolResult("CANCELLED by user", null, null, null)
        }
        val key = Triple(to, subject, body)
        val draftId = synchronized(drafts) { drafts.remove(key) } ?: api.createDraft(to, subject, body)
        val messageId = api.sendDraft(draftId)
        return ok("OK: 메일을 보냈어요${messageId?.let { " (message_id $it)" }.orEmpty()}")
    }

    private fun ok(output: String) = ToolResult(output, null, null, null)

    private fun cancelled() = ToolResult("CANCELLED by user", null, null, null)

    private fun fail(reason: String) = ToolResult("ERROR: $reason", null, null, null)

    private fun JsonObject.str(key: String): String? = when (val v = this[key]) {
        null, is JsonNull -> null
        is JsonPrimitive -> v.content
        else -> throw IllegalArgumentException("$key must be a string")
    }

    private fun JsonObject.need(key: String): String = str(key)?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("$key required")

    private companion object {
        const val MAX_DRAFTS = 20
        const val PREVIEW_CHARS = 60

        /** A mail body longer than this is shown cut, with the count of characters left out. */
        const val BODY_PREVIEW_CHARS = 4_000

        fun spec(name: String, description: String, vararg props: Pair<String, String>) = ToolSpec(
            name,
            "[Google connector] $description",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    for ((k, d) in props) putJsonObject(k) {
                        put("type", "string")
                        put("description", d)
                    }
                }
                putJsonArray("required") { props.filter { it.first != "subject" }.forEach { add(JsonPrimitive(it.first)) } }
            },
        )
    }
}
