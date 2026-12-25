package io.cryptoatlas.collector.script;

/**
 * What a name or a chain of names stands for, worked out from imports and declarations alone. Paths and units start with
 * the language, as in {@code js:crypto.createHash}, so that they never meet the names of Java classes.
 */
sealed interface Ref {

    /** Something a library offers. A call adds {@code ()}, so {@code hashlib.md5().hexdigest} is a path too. */
    record Lib(String path) implements Ref {
    }

    /** A file of the project. */
    record Module(String unit) implements Ref {
    }

    /** A class of the project. */
    record Kind(String unit) implements Ref {
    }

    /** An object of a class of the project. */
    record Instance(String unit) implements Ref {
    }

    record Function(String unit, String name) implements Ref {
    }

    /** A variable of a file, or a field of a class. */
    record Variable(String unit, String name) implements Ref {
    }

    /** A name that another file of the project offers. It is looked up once every file has been seen. */
    record Import(String unit, String name) implements Ref {
    }
}
