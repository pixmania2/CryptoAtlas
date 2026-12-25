package io.cryptoatlas.collector.script;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What every file of the project offers to the others. */
final class Modules {

    /** The name for all that a file offers at once, as {@code module.exports = something} does. */
    static final String WHOLE = "=";

    static final class Offer {
        final Map<String, Ref> names = new HashMap<>();
        /** Files whose names this one passes on. */
        final List<String> all = new ArrayList<>();
        /** Every function of the file, also those inside objects, such as {@code api.hash}. */
        final Set<String> functions = new HashSet<>();
    }

    static final class ClassInfo {
        final Set<String> methods = new HashSet<>();
        final Set<String> fields = new HashSet<>();
        /** Fields that hold a library object, when their declared type says which. */
        final Map<String, Ref> libraries = new HashMap<>();
        final List<Ref> supers = new ArrayList<>();
    }

    private final Set<String> files;
    private final Map<String, Offer> offers = new HashMap<>();
    private final Map<String, ClassInfo> classes = new HashMap<>();
    private final Map<String, List<String>> byLastName = new HashMap<>();

    /** @param files paths relative to the project, with forward slashes */
    Modules(Collection<String> files) {
        this.files = new HashSet<>(files);
        for (String f : files) {
            byLastName.computeIfAbsent(f.substring(f.lastIndexOf('/') + 1), k -> new ArrayList<>()).add(f);
        }
    }

    boolean has(String path) {
        return files.contains(path);
    }

    /** Files with this path at the end of their own. */
    List<String> endingWith(String path) {
        return byLastName.getOrDefault(path.substring(path.lastIndexOf('/') + 1), List.of()).stream()
                .filter(f -> f.equals(path) || f.endsWith("/" + path)).toList();
    }

    Offer offer(String unit) {
        return offers.computeIfAbsent(unit, k -> new Offer());
    }

    ClassInfo info(String unit) {
        return classes.computeIfAbsent(unit, k -> new ClassInfo());
    }

    /** Follows imports to what they really are. Null when that is not known. */
    Ref settle(Ref ref) {
        return settle(ref, 0);
    }

    private Ref settle(Ref ref, int depth) {
        return ref instanceof Ref.Import(String unit, String name) ? offered(unit, name, depth) : ref;
    }

    /** What a file offers under a name. */
    Ref offered(String unit, String name) {
        return offered(unit, name, 0);
    }

    private Ref offered(String unit, String name, int depth) {
        Offer offer = offers.get(unit);
        if (offer == null || depth > 20) {
            return null; // files can pass names on to each other in a circle
        }
        if (offer.names.containsKey(name)) {
            return settle(offer.names.get(name), depth + 1);
        }
        for (String passed : offer.all) {
            Ref found = offered(passed, name, depth + 1);
            if (found != null) {
                return found;
            }
        }
        Ref whole = name.equals(WHOLE) ? null : settle(offer.names.get(WHOLE), depth + 1);
        if (whole != null) {
            return member(whole, name, depth + 1);
        }
        return unit.startsWith("py:") && offers.containsKey(unit + "." + name) ? new Ref.Module(unit + "." + name) : null;
    }

    /** What {@code ref.name} is. */
    Ref member(Ref ref, String name) {
        return member(settle(ref), name, 0);
    }

    private Ref member(Ref ref, String name, int depth) {
        return switch (ref) {
            case Ref.Lib(String path) -> new Ref.Lib(Names.canonical(path + "." + name));
            case Ref.Module(String unit) -> offered(unit, name, depth);
            case Ref.Kind(String unit) -> inClass(unit, name, depth);
            case Ref.Instance(String unit) -> inClass(unit, name, depth);
            case Ref.Variable(String unit, String variable) -> offers.containsKey(unit) && offers.get(unit).functions.contains(variable + "." + name)
                    ? new Ref.Function(unit, variable + "." + name) : null;
            case null, default -> null;
        };
    }

    private Ref inClass(String unit, String name, int depth) {
        ClassInfo info = classes.get(unit);
        if (info == null || depth > 20) {
            return null;
        }
        if (info.methods.contains(name)) {
            return new Ref.Function(unit, name);
        }
        if (info.libraries.containsKey(name)) {
            return info.libraries.get(name);
        }
        if (info.fields.contains(name)) {
            return new Ref.Variable(unit, name);
        }
        for (Ref parent : info.supers) {
            if (settle(parent) instanceof Ref.Kind(String above)) {
                Ref found = inClass(above, name, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
