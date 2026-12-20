package ca.pkay.rcloneexplorer.util

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.deser.std.StdDeserializer
import io.github.x0b.rfc3339parser.Rfc3339Parser
import io.github.x0b.rfc3339parser.Rfc3339Strict
import java.io.IOException
import java.text.ParseException

class Rfc3339Deserializer() : StdDeserializer<Long>(Rfc3339Deserializer::class.java) {
    private val rfc3339Parser: Rfc3339Parser = Rfc3339Strict()

    @Throws(IOException::class)
    override fun deserialize(parser: JsonParser, ctxt: DeserializationContext): Long {
        val timeNode: JsonNode = parser.codec.readTree(parser)
        return try {
            rfc3339Parser.parseCalendar(timeNode.asText()).timeInMillis
        } catch (e: ParseException) {
            0L
        }
    }
}
