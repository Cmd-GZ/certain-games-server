package com.disaster.modifier;

import com.disaster.modifier.impl.OneHeartModifier;
import com.disaster.modifier.impl.PvpModifier;
import com.disaster.modifier.impl.SwapperModifier;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

public final class ModifierRegistry {

    private static final Map<String, Supplier<GameModifier>> FACTORIES = new LinkedHashMap<>();

    static {
        FACTORIES.put("one-heart", OneHeartModifier::new);
        FACTORIES.put("pvp", PvpModifier::new);
        FACTORIES.put("swapper", SwapperModifier::new);
    }

    private ModifierRegistry() {
    }

    public static boolean exists(String id) {
        return id != null && FACTORIES.containsKey(id);
    }

    public static GameModifier create(String id) {
        Supplier<GameModifier> supplier = FACTORIES.get(id);
        return supplier == null ? null : supplier.get();
    }
}
