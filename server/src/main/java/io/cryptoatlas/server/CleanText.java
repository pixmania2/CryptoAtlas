package io.cryptoatlas.server;

import org.springframework.boot.jackson.JacksonComponent;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdScalarDeserializer;

/**
 * Replaces the character with the number 0 in every text that arrives. PostgreSQL cannot store it, and without this a
 * single one in a scanned file would make the whole scan fail.
 */
@JacksonComponent
class CleanText extends StdScalarDeserializer<String> {

    CleanText() {
        super(String.class);
    }

    @Override
    public String deserialize(JsonParser parser, DeserializationContext context) {
        String text = parser.getValueAsString();
        return text == null ? null : text.replace('\0', '\ufffd');
    }
}
