package dev.huoying.recognition;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** Immutable, bundled definitions. Only the factory is shared across battles. */
public final class NinjaCatalog {
    public record Entry(String id, String fullName, String mechanism, List<String> tags,
                        String strategyId, Map<String, String> parameters, boolean enabled,
                        String addedIn, String releaseNote) {
        public Entry {
            tags = List.copyOf(tags);
            parameters = Map.copyOf(parameters);
        }
    }

    @FunctionalInterface
    public interface Strategy {
        /** Validate parameters at load time. Throw IllegalArgumentException for invalid settings. */
        Supplier<NinjaRule> compile(Map<String, String> parameters);
    }

    public enum Status { EMPTY, UNCONFIRMED, UNKNOWN, DISABLED, INVALID, MATCHED }

    private record Binding(Entry entry, Supplier<NinjaRule> factory) {}

    private static final NinjaCatalog PRODUCTION = bundledCatalog();

    private static NinjaCatalog bundledCatalog() {
        var boruto = new Entry("uzumaki-boruto-momoshiki", "漩涡博人[桃式显现]",
                "奥义点不超过两点时觉醒。常态和觉醒时，一技能派生抓取、二技能派生大玉螺旋丸均可消耗一豆。",
                List.of("觉醒", "一技能派生", "二技能派生", "主动消耗一豆"),
                "boruto-momoshiki", Map.of(), true, "0.2.18",
                "新增漩涡博人[桃式显现]专属判定，结合敌方掉血与扣一豆过滤主动派生。");
        return load(List.of(boruto), Map.of(boruto.strategyId(), parameters -> {
            if (!parameters.isEmpty()) throw new IllegalArgumentException("unexpected parameters");
            return BorutoMomoshikiRule::new;
        }));
    }

    private final Map<NinjaName, Binding> bindings;
    private final String error;

    private NinjaCatalog(Map<NinjaName, Binding> bindings, String error) {
        this.bindings = Map.copyOf(bindings);
        this.error = error;
    }

    public static NinjaCatalog production() {
        return PRODUCTION;
    }

    /** Reject a broken catalog as a unit so conflicting names never depend on insertion order. */
    public static NinjaCatalog load(List<Entry> entries, Map<String, Strategy> strategies) {
        var ids = new HashSet<String>();
        var bindings = new HashMap<NinjaName, Binding>();
        for (Entry entry : entries) {
            try {
                if (entry.id() == null || entry.id().isBlank() || !entry.id().equals(entry.id().strip()))
                    throw new IllegalArgumentException("invalid id");
                if (!ids.add(entry.id())) throw new IllegalArgumentException("duplicate id");
                if (entry.fullName() == null) throw new IllegalArgumentException("missing name");
                var name = new NinjaName(entry.fullName());
                if (bindings.containsKey(name)) throw new IllegalArgumentException("duplicate name " + name.key());
                Strategy strategy = entry.strategyId() == null ? null : strategies.get(entry.strategyId());
                if (strategy == null || entry.strategyId().isBlank())
                    throw new IllegalArgumentException("unknown strategy " + entry.strategyId());
                var factory = strategy.compile(entry.parameters());
                if (factory == null) throw new IllegalArgumentException("missing rule factory");
                bindings.put(name, new Binding(entry, factory));
            } catch (IllegalArgumentException invalid) {
                return new NinjaCatalog(Map.of(), entry.id() + ": " + invalid.getMessage());
            }
        }
        return new NinjaCatalog(bindings, "");
    }

    public int size() { return bindings.size(); }
    public String error() { return error; }

    /** Read-only names for display matching. Rule activation still goes through status(). */
    public Set<NinjaName> names() { return bindings.keySet(); }

    /** Return the original metadata even if a supported rule has been switched off. */
    public Optional<Entry> find(NinjaName name) {
        return name == null ? Optional.empty() : Optional.ofNullable(bindings.get(name)).map(Binding::entry);
    }

    public Status status(NinjaName name) {
        if (!error.isEmpty()) return Status.INVALID;
        if (bindings.isEmpty()) return Status.EMPTY;
        if (name == null) return Status.UNCONFIRMED;
        Binding binding = bindings.get(name);
        if (binding == null) return Status.UNKNOWN;
        return binding.entry().enabled() ? Status.MATCHED : Status.DISABLED;
    }

    NinjaRule newRule(NinjaName name) {
        return status(name) == Status.MATCHED ? bindings.get(name).factory().get() : null;
    }
}
