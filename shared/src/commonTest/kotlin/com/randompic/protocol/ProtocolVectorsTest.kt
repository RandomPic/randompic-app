package com.randompic.protocol

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Replays `protocol/vectors/`, the cross-platform contract of the wire format (decision D3).
 * See `protocol/vectors/README.md` for the file format and the rules for changing it.
 */
class ProtocolVectorsTest {

    private val vectors: Map<String, JsonObject> =
        readProtocolVectorFiles(MESSAGES_DIR).mapValues { Json.parseToJsonElement(it.value).jsonObject }

    private val rejected: Map<String, JsonObject> =
        readProtocolVectorFiles(REJECTED_DIR).mapValues { Json.parseToJsonElement(it.value).jsonObject }

    @Test
    fun theVectorDirectoriesAreFound() {
        assertTrue(vectors.isNotEmpty(), "no vector found in $MESSAGES_DIR")
        assertTrue(rejected.isNotEmpty(), "no vector found in $REJECTED_DIR")
    }

    @Test
    fun theCatalogAndTheFilesMatchOneToOne() {
        assertEquals(ProtocolVectorCatalog.byName.keys, vectors.keys, "catalog entries vs files in $MESSAGES_DIR")
        for (vector in ProtocolVectorCatalog.all) {
            val rendered = render(vector)
            assertEquals(
                rendered,
                vectors[vector.name],
                "$MESSAGES_DIR/${vector.name}.json differs from the catalog. With the current " +
                    "PROTOCOL_VERSION ($PROTOCOL_VERSION) it would read:\n${prettyJson.encodeToString(JsonObject.serializer(), rendered)}"
            )
        }
    }

    @Test
    fun everyVectorDecodesToItsExpectedMessage() {
        for ((name, vector) in vectors) {
            val entry = ProtocolVectorCatalog.byName[name] ?: fail("$name.json has no entry in ProtocolVectorCatalog")
            assertEquals(entry.message, ProtocolCodec.decode(wireBytes(name, vector)), "$name.json")
        }
    }

    @Test
    fun everyVectorReencodesByteForByte() {
        for ((name, vector) in vectors) {
            val bytes = wireBytes(name, vector)
            val decoded = assertNotNull(ProtocolCodec.decode(bytes), "$name.json does not decode")
            assertContentEquals(bytes, ProtocolCodec.encode(decoded), "$name.json does not re-encode identically")
        }
    }

    @Test
    fun theExpectedObjectMatchesTheWire() {
        for ((name, vector) in vectors) {
            val envelope = buildJsonObject {
                put("protocolVersion", PROTOCOL_VERSION)
                put("message", vector.getValue("expected"))
            }
            assertEquals(envelope, Json.parseToJsonElement(text(vector, "wire")), "$name.json: expected vs wire")
        }
    }

    @Test
    fun everyMessageTypeHasAVector() {
        val messageTypes = sealedSubclassNames(NetMessage.serializer().descriptor, deep = false)
        assertTrue("hello" in messageTypes && "bye" in messageTypes, "descriptor walk failed: $messageTypes")
        val covered = vectors.values.mapNotNull { (it["expected"] as? JsonObject)?.get("t")?.jsonPrimitive?.content }
        val missing = messageTypes - covered.toSet()
        assertTrue(missing.isEmpty(), "no vector in $MESSAGES_DIR for the message types $missing")
    }

    @Test
    fun everySealedTypeOnTheWireAppearsInAVector() {
        // Scoring strategies, import constraints, session structures and reveal policies travel
        // inside messages; a new subtype must get a vector too.
        val sealedTypes = sealedSubclassNames(Envelope.serializer().descriptor)
        assertTrue("scoring.timeWeighted" in sealedTypes, "descriptor walk failed: $sealedTypes")
        val covered = vectors.values.flatMap { discriminators(it.getValue("expected")) }.toSet()
        val missing = sealedTypes - covered
        assertTrue(missing.isEmpty(), "no vector in $MESSAGES_DIR uses the types $missing")
    }

    @Test
    fun everyRejectedVectorIsDropped() {
        for ((name, vector) in rejected) {
            val bytes = Base64.decode(text(vector, "wireBase64"))
            vector["wire"]?.let {
                assertContentEquals(it.jsonPrimitive.content.encodeToByteArray(), bytes, "rejected/$name.json: wire vs wireBase64")
            }
            assertNull(ProtocolCodec.decode(bytes), "rejected/$name.json was accepted")
        }
    }

    @Test
    fun rejectedVectorsCarryTheCurrentVersionUnlessTheyTestIt() {
        // Otherwise, after a version bump, they would all be dropped for their version alone and
        // stop testing what their name says.
        for ((name, vector) in rejected) {
            if (name.startsWith("version_")) continue
            val text = Base64.decode(text(vector, "wireBase64")).decodeToString()
            VERSION_FIELD.find(text)?.let {
                assertEquals(PROTOCOL_VERSION.toString(), it.groupValues[1], "rejected/$name.json carries another version")
            }
        }
    }

    private fun wireBytes(name: String, vector: JsonObject): ByteArray {
        val bytes = Base64.decode(text(vector, "wireBase64"))
        assertContentEquals(text(vector, "wire").encodeToByteArray(), bytes, "$name.json: wire vs wireBase64")
        return bytes
    }

    private fun text(vector: JsonObject, key: String): String =
        (vector[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("missing string field \"$key\"")

    companion object {
        const val MESSAGES_DIR = "protocol/vectors"
        const val REJECTED_DIR = "protocol/vectors/rejected"
        private val VERSION_FIELD = Regex("\"protocolVersion\":(-?\\d+)")

        @OptIn(ExperimentalSerializationApi::class)
        private val prettyJson = Json {
            prettyPrint = true
            prettyPrintIndent = "  "
        }

        /** The content a vector file must have, built from the catalog and the current codec. */
        fun render(vector: ProtocolVector): JsonObject {
            val bytes = ProtocolCodec.encode(vector.message)
            val wire = bytes.decodeToString()
            return buildJsonObject {
                put("description", vector.description)
                put("expected", Json.parseToJsonElement(wire).jsonObject.getValue("message"))
                put("wire", wire)
                put("wireBase64", Base64.encode(bytes))
            }
        }

        /** Serial names of the sealed subtypes of [root], and with [deep] of every one reachable from it. */
        @OptIn(ExperimentalSerializationApi::class)
        fun sealedSubclassNames(root: SerialDescriptor, deep: Boolean = true): Set<String> {
            val names = mutableSetOf<String>()
            val visited = mutableSetOf<String>()
            fun walk(descriptor: SerialDescriptor) {
                if (!visited.add(descriptor.serialName)) return
                if (descriptor.kind == PolymorphicKind.SEALED) {
                    // Element 0 is the type name, element 1 lists the subclasses by serial name.
                    val subclasses = descriptor.getElementDescriptor(1)
                    for (i in 0 until subclasses.elementsCount) {
                        names += subclasses.getElementName(i)
                        if (deep) walk(subclasses.getElementDescriptor(i))
                    }
                } else {
                    for (i in 0 until descriptor.elementsCount) walk(descriptor.getElementDescriptor(i))
                }
            }
            walk(root)
            return names
        }

        /** Every value of the "t" class discriminator inside [element]. */
        fun discriminators(element: JsonElement): List<String> = when (element) {
            is JsonObject -> listOfNotNull((element["t"] as? JsonPrimitive)?.content) +
                element.values.flatMap { discriminators(it) }
            is JsonArray -> element.flatMap { discriminators(it) }
            else -> emptyList()
        }
    }
}
