package io.cryptoatlas.collector.bytecode;

import io.cryptoatlas.collector.code.CodeUnit;
import io.cryptoatlas.collector.code.CodeUnit.Method;
import io.cryptoatlas.collector.code.Expr;
import io.cryptoatlas.collector.code.Project;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Works out which methods can run, starting from the application's entry points. A virtual call reaches an override
 * only if some reachable code creates an object of that class.
 */
final class CallGraph {

    /** @param caller null for an entry point */
    record Arrival(Method caller, int line) {
    }

    private record Signature(String name, int arguments) {
    }

    private final Project project;
    private final Map<Method, Arrival> reached = new IdentityHashMap<>();
    private final Deque<Method> work = new ArrayDeque<>();
    private final Set<String> created = new HashSet<>();
    private final Set<String> initialized = new HashSet<>();
    /** Virtual calls seen so far, by the type they were made on, so that classes created later are also considered. */
    private final Map<String, Map<Signature, Arrival>> calls = new HashMap<>();
    private final Map<String, Set<String>> supertypes = new HashMap<>();
    private final Map<String, Set<String>> createdSubtypes = new HashMap<>();
    private final Map<String, Optional<Set<String>>> libraryMethods = new HashMap<>();

    CallGraph(Project project, Collection<Method> entries) {
        this.project = project;
        for (Method entry : entries) {
            Arrival start = new Arrival(null, entry.line);
            reach(entry, start);
            create(entry.owner.name, start);
        }
        while (!work.isEmpty()) {
            Method m = work.poll();
            for (Expr site : m.sites) {
                visit(m, site);
            }
        }
    }

    boolean reaches(Method method) {
        return reached.containsKey(method);
    }

    /** The calls that lead to a method, entry point first. */
    List<Method> path(Method method) {
        List<Method> path = new ArrayList<>();
        for (Method m = method; m != null; m = reached.get(m).caller) {
            path.addFirst(m);
        }
        return path;
    }

    private void reach(Method method, Arrival from) {
        if (reached.putIfAbsent(method, from) == null) {
            work.add(method);
            initialize(method.owner.name, from);
        }
    }

    private void visit(Method m, Expr site) {
        Arrival here = new Arrival(m, site.line());
        switch (site) {
            case Expr.New n -> {
                create(n.type(), here);
                CodeUnit unit = project.unit(n.type());
                if (unit != null) {
                    unit.methods.stream().filter(c -> c.name.equals("<init>") && c.accepts(n.args().size())).forEach(c -> reach(c, here));
                }
            }
            case Expr.Field f -> initialize(f.owner(), here);
            case Expr.Call c -> {
                initialize(c.owner(), here);
                Signature signature = new Signature(c.name(), c.args().size());
                project.inherited(c.owner(), c.name(), c.args().size()).forEach(t -> reach(t, here));
                boolean virtual = c.target() != null && !(c.target() instanceof Expr.This t && !t.type().equals(m.owner.name));
                if (virtual && calls.computeIfAbsent(c.owner(), k -> new HashMap<>()).putIfAbsent(signature, here) == null) {
                    for (String type : List.copyOf(createdSubtypes.getOrDefault(c.owner(), Set.of()))) {
                        dispatch(type, signature, here);
                    }
                }
                if (c.name().equals("forName") && c.owner().equals("java.lang.Class") && !c.args().isEmpty()
                        && c.args().getFirst() instanceof Expr.Literal(String type, int line)) {
                    create(type, here);
                    noArgumentConstructor(type, here);
                }
            }
            default -> {
            }
        }
    }

    private void noArgumentConstructor(String type, Arrival from) {
        CodeUnit unit = project.unit(type);
        if (unit != null) {
            unit.methods.stream().filter(c -> c.name.equals("<init>") && c.params.isEmpty()).forEach(c -> reach(c, from));
        }
    }

    private void dispatch(String type, Signature call, Arrival from) {
        project.inherited(type, call.name, call.arguments).forEach(t -> reach(t, from));
    }

    private void create(String type, Arrival from) {
        CodeUnit unit = project.unit(type);
        if (unit == null || !created.add(type)) {
            return;
        }
        initialize(type, from);
        for (String parent : supertypes(type)) {
            createdSubtypes.computeIfAbsent(parent, k -> new LinkedHashSet<>()).add(type);
            Map.copyOf(calls.getOrDefault(parent, Map.of())).forEach((call, caller) -> dispatch(type, call, caller));
            if (project.unit(parent) == null) {
                callbacks(type, parent, from);
            }
        }
    }

    /** A library may call any method of its own that this class overrides, such as {@code Runnable.run}. */
    private void callbacks(String type, String libraryType, Arrival from) {
        Optional<Set<String>> known = libraryMethods.computeIfAbsent(libraryType, CallGraph::methodsOf);
        for (String owner : supertypes(type)) {
            CodeUnit unit = project.unit(owner);
            if (unit != null) {
                unit.methods.stream().filter(m -> !m.name.startsWith("<") && !m.name.startsWith("lambda$"))
                        .filter(m -> known.isEmpty() || known.get().contains(m.name)).forEach(m -> reach(m, from));
            }
        }
    }

    /** Method names of a JDK type; empty when the type is from a library that was not given to the scan. */
    private static Optional<Set<String>> methodsOf(String type) {
        try {
            Class<?> c = Class.forName(type, false, ClassLoader.getPlatformClassLoader());
            Set<String> names = Arrays.stream(c.getMethods()).map(java.lang.reflect.Method::getName).collect(Collectors.toSet());
            for (Class<?> k = c; k != null; k = k.getSuperclass()) {
                Arrays.stream(k.getDeclaredMethods()).map(java.lang.reflect.Method::getName).forEach(names::add);
            }
            Arrays.stream(Object.class.getDeclaredMethods()).map(java.lang.reflect.Method::getName).forEach(names::remove);
            return Optional.of(names);
        } catch (ClassNotFoundException | LinkageError e) {
            return Optional.empty();
        }
    }

    private void initialize(String type, Arrival from) {
        CodeUnit unit = project.unit(type);
        if (unit != null && initialized.add(type)) {
            unit.methods.stream().filter(m -> m.name.equals("<clinit>")).forEach(m -> reach(m, from));
            unit.supertypes.forEach(s -> initialize(s, from));
        }
    }

    /** The type itself and everything above it. */
    private Set<String> supertypes(String type) {
        Set<String> known = supertypes.get(type);
        if (known != null) {
            return known;
        }
        Set<String> all = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>(List.of(type));
        while (!queue.isEmpty()) {
            String next = queue.poll();
            CodeUnit unit = all.add(next) ? project.unit(next) : null;
            if (unit != null) {
                queue.addAll(unit.supertypes);
            }
        }
        supertypes.put(type, all);
        return all;
    }
}
