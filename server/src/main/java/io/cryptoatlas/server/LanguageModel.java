package io.cryptoatlas.server;

import java.util.Map;

/** Something that can answer a question written in words. */
interface LanguageModel {

    String name();

    /** Where the question goes, in words for the person who decides whether to send it. */
    String place();

    /**
     * @param shape a JSON Schema that the answer must follow, or null for plain text
     * @throws Problem when there is no complete answer
     */
    String ask(String task, String question, Map<String, Object> shape);
}
