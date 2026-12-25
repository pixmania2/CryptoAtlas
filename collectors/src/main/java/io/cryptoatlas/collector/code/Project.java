package io.cryptoatlas.collector.code;

import io.cryptoatlas.collector.code.CodeUnit.Method;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Everything lowered from one scan, with the lookups that value tracking needs. */
public final class Project {

    /** A call or constructor, and the method that contains it. {@code args} may come from an enum constant. */
    public record CallSite(Expr site, Expr target, List<Expr> args, Method caller, int line) {
    }

    private final List<CodeUnit> units;
    private final Map<String, CodeUnit> byName = new HashMap<>();
    private final Map<String, List<CodeUnit>> subtypes = new HashMap<>();
    private final Map<String, List<CallSite>> callsByName = new HashMap<>();
    private final Map<String, List<CallSite>> constructions = new HashMap<>();
    private final Config config;
    private Predicate<Method> live = m -> true;

    public Project(Collection<CodeUnit> units, Config config) {
        this.units = List.copyOf(units);
        this.config = config;
        for (CodeUnit unit : units) {
            // The same class name can appear twice, in main and test or in two modules. Prefer production code.
            byName.merge(unit.name, unit, (a, b) -> a.test && !b.test ? b : a);
            unit.supertypes.forEach(s -> subtypes.computeIfAbsent(s, k -> new ArrayList<>()).add(unit));
        }
        for (CodeUnit unit : units) {
            for (Method method : unit.methods) {
                for (Expr site : method.sites) {
                    if (site instanceof Expr.Call c) {
                        callsByName.computeIfAbsent(c.name(), k -> new ArrayList<>())
                                .add(new CallSite(c, c.target(), c.args(), method, c.line()));
                    } else if (site instanceof Expr.New n && n.type() != null) {
                        constructions.computeIfAbsent(n.type(), k -> new ArrayList<>())
                                .add(new CallSite(n, null, n.args(), method, n.line()));
                    }
                }
            }
            Method initializer = unit.methods.stream().filter(m -> m.name.equals("<clinit>")).findFirst().orElse(null);
            for (CodeUnit.Constant constant : unit.constants) {
                constructions.computeIfAbsent(unit.name, k -> new ArrayList<>())
                        .add(new CallSite(null, null, constant.args(), initializer, constant.line()));
            }
        }
    }

    /** Ignores the values passed by methods that never run, such as the unused parts of a library. */
    public void onlyCallersIn(Predicate<Method> methods) {
        live = methods;
    }

    public List<CodeUnit> units() {
        return units;
    }

    public Config config() {
        return config;
    }

    public CodeUnit unit(String name) {
        return name == null ? null : byName.get(name);
    }

    List<CallSite> constructions(String type) {
        return constructions.getOrDefault(type, List.of()).stream().filter(c -> c.caller() == null || live.test(c.caller())).toList();
    }

    /** Calls that can run {@code method}, including calls made through a supertype. */
    List<CallSite> callers(Method method) {
        if (method.name.equals("<init>")) {
            return constructions(method.owner.name).stream().filter(c -> method.accepts(c.args().size())).toList();
        }
        List<CallSite> callers = new ArrayList<>();
        for (CallSite call : callsByName.getOrDefault(method.name, List.of())) {
            Expr.Call site = (Expr.Call) call.site();
            String owner = site.owner();
            if (method.flexible && owner == null && site.target() != null && method.owner.name.contains("$")) {
                if (live.test(call.caller())) {
                    callers.add(call); // an object of a kind that is not known, with a method of this name
                }
                continue;
            }
            boolean reference = call.args().size() == 1 && call.args().getFirst() instanceof Expr.Unknown;
            if (live.test(call.caller()) && (method.accepts(call.args().size()) || reference)
                    && (isSubtype(method.owner.name, owner) || isSubtype(owner, method.owner.name))) {
                callers.add(call);
            }
        }
        return callers;
    }

    /** Implementations a call can reach: the declared or inherited method, plus overrides in subtypes. */
    List<Method> targets(String owner, String name, int argumentCount) {
        List<Method> found = new ArrayList<>();
        Method inherited = declared(owner, name, argumentCount, new HashSet<>());
        if (inherited != null) {
            found.add(inherited);
        }
        for (CodeUnit subtype : allSubtypes(owner)) {
            subtype.methods.stream().filter(m -> m.name.equals(name) && m.accepts(argumentCount)).forEach(m -> {
                if (!found.contains(m)) {
                    found.add(m);
                }
            });
        }
        return found;
    }

    /** The one implementation {@code super.name()} runs, whatever subtypes do. */
    public List<Method> inherited(String owner, String name, int argumentCount) {
        Method method = declared(owner, name, argumentCount, new HashSet<>());
        return method == null ? List.of() : List.of(method);
    }

    private Method declared(String owner, String name, int argumentCount, Set<String> seen) {
        CodeUnit unit = unit(owner);
        if (unit == null || !seen.add(owner)) {
            return null;
        }
        for (Method m : unit.methods) {
            if (m.name.equals(name) && m.accepts(argumentCount)) {
                return m;
            }
        }
        for (String supertype : unit.supertypes) {
            Method m = declared(supertype, name, argumentCount, seen);
            if (m != null) {
                return m;
            }
        }
        return null;
    }

    Collection<CodeUnit> allSubtypes(String owner) {
        Map<String, CodeUnit> found = new LinkedHashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(owner == null ? "" : owner);
        while (!queue.isEmpty()) {
            for (CodeUnit u : subtypes.getOrDefault(queue.poll(), List.of())) {
                if (found.putIfAbsent(u.name, u) == null) {
                    queue.add(u.name);
                }
            }
        }
        return found.values();
    }

    boolean isSubtype(String type, String supertype) {
        if (type == null || supertype == null) {
            return false;
        }
        if (type.equals(supertype)) {
            return true;
        }
        CodeUnit unit = unit(type);
        return unit != null && unit.supertypes.stream().anyMatch(s -> !s.equals(type) && isSubtype(s, supertype));
    }

    /** The class that declares a field, looking up through supertypes and enclosing classes. */
    CodeUnit fieldOwner(String type, String field) {
        for (String name = type; name != null; name = enclosing(name)) {
            CodeUnit found = inheritedFieldOwner(name, field, new HashSet<>());
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static String enclosing(String name) {
        int dollar = name.lastIndexOf('$');
        return dollar < 0 ? null : name.substring(0, dollar);
    }

    private CodeUnit inheritedFieldOwner(String type, String field, Set<String> seen) {
        CodeUnit unit = unit(type);
        if (unit == null || !seen.add(type)) {
            return null;
        }
        if (unit.fields.stream().anyMatch(f -> f.name().equals(field))
                || unit.constants.stream().anyMatch(c -> c.name().equals(field))) {
            return unit;
        }
        for (String supertype : unit.supertypes) {
            CodeUnit found = inheritedFieldOwner(supertype, field, seen);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
