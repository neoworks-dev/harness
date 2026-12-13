// The resolved view (protocol/schemas/view.schema.json): what view.subscribe sends. Hand-written
// subset of the generated TS/Go/Rust types. Every tagged union decodes unknown tags into its
// Unknown variant instead of failing, and enum-like fields stay strings, so a newer daemon never
// breaks the app: renderers draw Unknown as a plain fallback.
package dev.neoworks.neo.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * A JSON tagged union: picks the variant by `tag`, Unknown for any tag it doesn't know. Written
 * back with its tag, so what is read reads again the same (the phone keeps views on disk).
 */
abstract class TaggedSerializer<T : Any>(
    @Suppress("UNUSED_PARAMETER") base: kotlin.reflect.KClass<T>,
    private val tag: String,
    private val variants: Map<String, KSerializer<out T>>,
    private val unknown: KSerializer<out T>,
) : KSerializer<T> {
    // JSON only: the shape is whatever the variant's is.
    override val descriptor: SerialDescriptor = JsonObject.serializer().descriptor

    override fun deserialize(decoder: Decoder): T {
        val input = decoder as JsonDecoder
        val element = input.decodeJsonElement()
        val name = (element as? JsonObject)?.get(tag)?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        return input.json.decodeFromJsonElement(variants[name] ?: unknown, element)
    }

    /** Each variant by its class's name, which is its serial name (proguard-rules.pro keeps it). */
    private val byClass = variants.entries.associateBy { it.value.descriptor.serialName }

    @Suppress("UNCHECKED_CAST")
    override fun serialize(encoder: Encoder, value: T) {
        val out = encoder as JsonEncoder
        val variant = byClass[value.javaClass.name]
        // Not a known variant: Unknown, which carries its own tag (or none) as a field.
        val body = out.json.encodeToJsonElement((variant?.value ?: unknown) as KSerializer<T>, value)
        out.encodeJsonElement(if (variant != null && body is JsonObject) JsonObject(mapOf(tag to JsonPrimitive(variant.key)) + body) else body)
    }
}

// ---- Components ----------------------------------------------------------------------------

@Serializable(with = ComponentSerializer::class)
sealed interface Component

@Serializable
data class CardComponent(
    val title: String? = null,
    val tone: String? = null,
    val children: List<Component> = emptyList(),
) : Component

@Serializable
data class RowComponent(val gap: String? = null, val children: List<Component> = emptyList()) : Component

@Serializable
data class StackComponent(val gap: String? = null, val children: List<Component> = emptyList()) : Component

/** role: title | body | code. */
@Serializable
data class TextComponent(
    val role: String? = null,
    val tone: String? = null,
    val blocks: List<Block> = emptyList(),
) : Component

@Serializable
data class ImageComponent(
    /** A file path, an asset:// handle or a URL; the app loads asset:// from the daemon's /assets. */
    val src: String,
    val alt: String? = null,
    val caption: String? = null,
    val width: Int? = null,
    val height: Int? = null,
) : Component

@Serializable
data class FileComponent(val path: String, val name: String? = null) : Component

@Serializable
data class CodeComponent(val code: String, val language: String? = null) : Component

@Serializable
data class DiffComponent(val path: String? = null, val lines: List<DiffLine> = emptyList()) : Component

/** kind: context | add | remove | hunk. */
@Serializable
data class DiffLine(val kind: String, val text: String, val old: Int? = null, val new: Int? = null)

@Serializable
data class TableComponent(val columns: List<String> = emptyList(), val rows: List<List<String>> = emptyList()) : Component

@Serializable
data class KvComponent(val items: List<KvItem> = emptyList()) : Component

@Serializable
data class KvItem(val key: String, val value: String, val tone: String? = null)

/** value: a fraction from 0 to 1. */
@Serializable
data class ProgressComponent(val value: Double, val label: String? = null) : Component

/**
 * Pressing it sends ui.action {session, ref: the item's ref, action, args}. `copy:<text>` actions
 * are the client's own (copy the rest). `neo.permit` / `neo.choose` answer a permission request or a
 * choice; `note` means a note for the agent may go along (args.note), `input` that the press asks
 * for text first (args.value), `stays` that the card stays open (args.stay). `deadline`: Unix ms
 * when the daemon picks this button by itself.
 */
@Serializable
data class ButtonComponent(
    val label: String,
    val action: String,
    val args: JsonElement? = null,
    val key: String? = null,
    val current: Boolean? = null,
    val note: Boolean? = null,
    val stays: Boolean? = null,
    val input: OptionInput? = null,
    val deadline: Long? = null,
) : Component

@Serializable
data class OptionInput(val value: String? = null, val multiline: Boolean? = null)

@Serializable
data class LinkComponent(val url: String, val text: String? = null) : Component

/** An evaluated neoui program (docs/neoui.md). */
@Serializable
data class NeoUiComponent(val ui: UiDoc) : Component

/** A component type this app doesn't know yet. */
@Serializable
data class UnknownComponent(val type: String? = null) : Component

object ComponentSerializer : TaggedSerializer<Component>(
    Component::class,
    "type",
    mapOf(
        "card" to CardComponent.serializer(),
        "row" to RowComponent.serializer(),
        "stack" to StackComponent.serializer(),
        "text" to TextComponent.serializer(),
        "image" to ImageComponent.serializer(),
        "file" to FileComponent.serializer(),
        "code" to CodeComponent.serializer(),
        "diff" to DiffComponent.serializer(),
        "table" to TableComponent.serializer(),
        "kv" to KvComponent.serializer(),
        "progress" to ProgressComponent.serializer(),
        "button" to ButtonComponent.serializer(),
        "link" to LinkComponent.serializer(),
        "neoui" to NeoUiComponent.serializer(),
    ),
    UnknownComponent.serializer(),
)

// ---- Markdown blocks (TextComponent.blocks) ------------------------------------------------

@Serializable(with = BlockSerializer::class)
sealed interface Block

@Serializable
data class ParagraphBlock(val spans: List<Span> = emptyList()) : Block

@Serializable
data class HeadingBlock(val level: Int = 1, val spans: List<Span> = emptyList()) : Block

@Serializable
data class ListBlock(val ordered: Boolean = false, val start: Int? = null, val items: List<ListEntry> = emptyList()) : Block

@Serializable
data class ListEntry(val checked: Boolean? = null, val blocks: List<Block> = emptyList())

@Serializable
data class CodeBlock(val code: String, val language: String? = null) : Block

@Serializable
data class QuoteBlock(val blocks: List<Block> = emptyList()) : Block

@Serializable
data object RuleBlock : Block

/** align: left | center | right per column. */
@Serializable
data class TableBlock(
    val header: List<TableCell> = emptyList(),
    val rows: List<List<TableCell>> = emptyList(),
    val align: List<String>? = null,
) : Block

@Serializable
data class TableCell(val spans: List<Span> = emptyList())

/** A ```neoui fence in the agent's message, evaluated by the daemon. */
@Serializable
data class NeoUiBlock(val ui: UiDoc) : Block

@Serializable
data class UnknownBlock(val type: String? = null) : Block

object BlockSerializer : TaggedSerializer<Block>(
    Block::class,
    "type",
    mapOf(
        "paragraph" to ParagraphBlock.serializer(),
        "heading" to HeadingBlock.serializer(),
        "list" to ListBlock.serializer(),
        "code_block" to CodeBlock.serializer(),
        "quote" to QuoteBlock.serializer(),
        "rule" to RuleBlock.serializer(),
        "table_block" to TableBlock.serializer(),
        "neoui" to NeoUiBlock.serializer(),
    ),
    UnknownBlock.serializer(),
)

@Serializable
data class Span(
    val text: String,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val code: Boolean? = null,
    val strike: Boolean? = null,
    val href: String? = null,
)

// ---- neoui ---------------------------------------------------------------------------------

/** One evaluated neoui program; `id` addresses it in neoui.input / neoui.press actions. */
@Serializable
data class UiDoc(
    val id: String,
    val root: UiNode? = null,
    val streaming: Boolean? = null,
    val errors: List<UiError>? = null,
)

/**
 * An evaluated neo library component (docs/neoui.md: Card, Metric, Table, Button…). Props are
 * concrete JSON; a prop value that is an object with `component` is a child node, and `children`
 * is usually an array of them. Use [childNodes] / [UiNode.of] to read them.
 */
@Serializable
data class UiNode(
    val component: String,
    val key: String? = null,
    val partial: Boolean? = null,
    val props: JsonObject = JsonObject(emptyMap()),
) {
    companion object {
        /** A prop value as a node, when it is one. */
        fun of(element: JsonElement?): UiNode? {
            val obj = element as? JsonObject ?: return null
            if (obj["component"] == null) return null
            return runCatching { NeoJson.decodeFromJsonElement(serializer(), obj) }.getOrNull()
        }
    }

    /** The nodes under `children` (an array of nodes, or one node). */
    fun childNodes(): List<UiNode> = when (val children = props["children"]) {
        is JsonArray ->children.mapNotNull { of(it) }
        is JsonObject -> listOfNotNull(of(children))
        else -> emptyList()
    }
}

@Serializable
data class UiError(val code: String, val message: String, val statementId: String? = null)

// ---- Items, snapshots, patches -------------------------------------------------------------

/**
 * One entry of the chat as drawn. kind: user | agent | thought | tool | notice. state: pending |
 * running | done | failed. `place` is set on a surface (bottom | side | page), not a chat item.
 */
@Serializable
data class ViewItem(
    val ref: String,
    val kind: String,
    val label: String? = null,
    val state: String? = null,
    val command: String? = null,
    val description: String? = null,
    /** A tool call's input as readable text (pretty-printed JSON), when the label and command don't say it. */
    val input: String? = null,
    val component: Component,
    val place: String? = null,
)

@Serializable
data class ViewSnapshot(
    val session: String,
    val agent: String? = null,
    val seq: Long,
    val items: List<ViewItem> = emptyList(),
    /** How many items come ahead of these (view.subscribe with tail); view.page brings them. */
    val before: Int? = null,
    val surfaces: List<ViewItem>? = null,
)

@Serializable
data class ViewPage(
    val session: String,
    val agent: String? = null,
    val items: List<ViewItem> = emptyList(),
    val before: Int? = null,
)

@Serializable
data class ViewPatch(val session: String, val agent: String? = null, val seq: Long, val ops: List<ViewOp> = emptyList())

@Serializable(with = ViewOpSerializer::class)
sealed interface ViewOp

/** Replace the item with this ref, or append it when it's new (`appended`). */
@Serializable
data class SetViewOp(val item: ViewItem, val appended: Boolean? = null) : ViewOp

/**
 * Streaming text: in the text component at `path` (child indexes from the item's component; [] is
 * the component itself), replace blocks[from..] with these.
 */
@Serializable
data class BlocksViewOp(val ref: String, val path: List<Int> = emptyList(), val from: Int, val blocks: List<Block> = emptyList()) : ViewOp

@Serializable
data class RemoveViewOp(val ref: String) : ViewOp

@Serializable
data class UnknownViewOp(val op: String? = null) : ViewOp

object ViewOpSerializer : TaggedSerializer<ViewOp>(
    ViewOp::class,
    "op",
    mapOf(
        "set" to SetViewOp.serializer(),
        "blocks" to BlocksViewOp.serializer(),
        "remove" to RemoveViewOp.serializer(),
    ),
    UnknownViewOp.serializer(),
)

// ---- Theme ---------------------------------------------------------------------------------

@Serializable
data class Theme(val name: String, val colors: ThemeColors)

/** CSS colors (#rrggbb). */
@Serializable
data class ThemeColors(
    val fg: String,
    val bg: String,
    val surface: String,
    val border: String,
    val accent: String,
    val muted: String,
    val success: String,
    val danger: String,
)
