package dev.lead.joinquitdisplay;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicesManager;

/**
 * Optional bridge to the PlayerTitles plugin.
 *
 * <p>PlayerTitles exposes {@code com.example.playertitles.api.TitleProvider} through the Bukkit
 * services manager. This bridge looks the service up by class name and calls
 * {@code getTitleComponent(UUID)} reflectively, so PlayerTitles is not a compile-time
 * dependency and servers without it still load this plugin unchanged.
 *
 * <p>Every failure degrades to "no title": the caller then falls back to {@code titles.entries}.
 */
final class PlayerTitlesBridge {

    static final String SERVICE_CLASS = "com.example.playertitles.api.TitleProvider";
    static final String TITLE_METHOD = "getTitleComponent";

    private final ServicesManager services;
    private Object provider;
    private Method titleMethod;
    private boolean warned;

    PlayerTitlesBridge(ServicesManager services) {
        this.services = services;
    }

    static PlayerTitlesBridge create() {
        return new PlayerTitlesBridge(Bukkit.getServicesManager());
    }

    /**
     * @return the player's equipped title (already wrapped in its brackets), or null when the
     *         plugin is missing, the player has no title, or the call failed.
     */
    Component title(UUID playerId) {
        Object owner = provider();
        if (owner == null) {
            return null;
        }
        try {
            Object value = titleMethod.invoke(owner, playerId);
            return value instanceof Component ? (Component) value : null;
        } catch (InvocationTargetException e) {
            reset();
            warn("reading a PlayerTitles title failed; showing no title this time", e.getTargetException());
            return null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            reset();
            warn("reading a PlayerTitles title failed; showing no title this time", e);
            return null;
        }
    }

    /** Whether a PlayerTitles service was found (cached after the first lookup). */
    boolean bound() {
        return provider() != null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Object provider() {
        if (provider != null) {
            return provider;
        }
        ServicesManager manager = services;
        if (manager == null) {
            return null;
        }

        for (Class<?> service : manager.getKnownServices()) {
            if (!SERVICE_CLASS.equals(service.getName())) {
                continue;
            }
            RegisteredServiceProvider<?> registration = manager.getRegistration((Class) service);
            if (registration == null) {
                continue;
            }
            try {
                Method method = service.getMethod(TITLE_METHOD, UUID.class);
                provider = registration.getProvider();
                titleMethod = method;
                return provider;
            } catch (NoSuchMethodException e) {
                warn("PlayerTitles has no " + TITLE_METHOD + "(UUID); %title% uses titles.entries", null);
                return null;
            }
        }
        return null;
    }

    private void reset() {
        provider = null;
        titleMethod = null;
    }

    private void warn(String message, Throwable cause) {
        if (warned) {
            return;
        }
        warned = true;
        if (cause == null) {
            Bukkit.getLogger().warning("[JoinQuitDisplay] " + message);
        } else {
            Bukkit.getLogger().warning("[JoinQuitDisplay] " + message + ": " + cause);
        }
    }
}
