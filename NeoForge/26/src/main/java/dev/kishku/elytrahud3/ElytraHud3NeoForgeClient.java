package dev.kishku.elytrahud3;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.function.Consumer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/** NeoForge client bootstrap: HUD layer + per-tick data update + config screen (no ModMenu needed). */
public final class ElytraHud3NeoForgeClient {
    private ElytraHud3NeoForgeClient() {}

    public static void init(ModContainer mod, IEventBus bus) {
        // NOTE: do NOT touch Minecraft.getInstance() here -- during @Mod construction it can be null.
        registerLayerListener(bus);
        NeoForge.EVENT_BUS.addListener(ElytraHud3NeoForgeClient::onClientTick);
        mod.registerExtensionPoint(IConfigScreenFactory.class,
            (container, parent) -> new ElytraHudConfigScreen(parent));
    }

    /** Resolve the client + renderer lazily; getInstance() is reliably non-null by first tick/frame. */
    private static void ensureClient() {
        if (Common.client == null) {
            Common.client = Minecraft.getInstance();
        }
        if (Common.hudRenderer == null && Common.client != null) {
            Common.hudRenderer = new HudRenderer(Common.client);
        }
    }

    /**
     * NeoForge renamed the layer API from Gui* to Hud* inside the 26.4 betas (26.4.0.0-beta still has
     * GuiLayer / RegisterGuiLayersEvent / VanillaGuiLayers; 26.4.0.19-beta has HudLayer /
     * RegisterHudLayersEvent / VanillaHudLayers, same members). Both names are resolved at run time, so one
     * jar loads on either and the declared NeoForge floor does not have to move.
     */
    private static final String[] LAYER_EVENT = {
        "net.neoforged.neoforge.client.event.RegisterHudLayersEvent",
        "net.neoforged.neoforge.client.event.RegisterGuiLayersEvent"};
    private static final String[] LAYER_TYPE = {
        "net.neoforged.neoforge.client.gui.HudLayer",
        "net.neoforged.neoforge.client.gui.GuiLayer"};
    private static final String[] VANILLA_LAYERS = {
        "net.neoforged.neoforge.client.gui.VanillaHudLayers",
        "net.neoforged.neoforge.client.gui.VanillaGuiLayers"};

    private static Class<?> firstClass(String... names) {
        for (String name : names) {
            try {
                return Class.forName(name);
            } catch (ClassNotFoundException e) {
                // try the next spelling
            }
        }
        throw new IllegalStateException("None of these NeoForge classes exist: " + String.join(", ", names));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void registerLayerListener(IEventBus bus) {
        Class<? extends Event> eventClass = (Class<? extends Event>) firstClass(LAYER_EVENT);
        bus.addListener(EventPriority.NORMAL, false, (Class) eventClass,
            (Consumer) ElytraHud3NeoForgeClient::registerGuiLayers);
    }

    private static void registerGuiLayers(Object event) {
        try {
            // Draw just below the hotbar (equivalent to Fabric's attachElementBefore(HOTBAR)).
            Identifier hotbar = (Identifier) firstClass(VANILLA_LAYERS).getField("HOTBAR").get(null);
            Method registerBelow = null;
            for (Method m : event.getClass().getMethods()) {
                if (m.getName().equals("registerBelow") && m.getParameterCount() == 3) {
                    registerBelow = m;
                }
            }
            if (registerBelow == null) {
                throw new NoSuchMethodException(event.getClass().getName() + ".registerBelow(3 args)");
            }
            registerBelow.invoke(event, hotbar, Identifier.fromNamespaceAndPath(Common.MODID, "hud"), hudLayer());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not register the ElytraHud3 HUD layer", e);
        }
    }

    /**
     * The layer lost its DeltaTracker parameter at 26.4. This one source builds every 26.x jar, and a
     * lambda cannot satisfy both shapes, so the layer is a proxy that takes whatever arrives.
     */
    private static Object hudLayer() {
        Class<?> layerType = firstClass(LAYER_TYPE);
        return Proxy.newProxyInstance(layerType.getClassLoader(), new Class<?>[] {layerType},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> Common.MODID + ":hud";
                    };
                }
                DeltaTracker delta = args.length > 1
                    ? (DeltaTracker) args[1] : Minecraft.getInstance().getDeltaTracker();
                draw((GuiGraphicsExtractor) args[0], delta);
                return null;
            });
    }
    private static void draw(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        ElytraHudConfig config = Common.CONFIG;
        if (config == null || !config.modEnabled) {
            return;
        }
        ensureClient();
        Minecraft client = Common.client;
        if (client == null || Common.hudRenderer == null) {
            return;
        }
        var player = client.player;
        if (player == null) {
            return;
        }
        if (!config.alwaysDisplayHud && !(player.isFallFlying() && !player.getAbilities().flying)) {
            return;
        }
        Common.hudRenderer.render(graphics, delta);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        ElytraHudConfig config = Common.CONFIG;
        if (config == null || !config.modEnabled) {
            return;
        }
        ensureClient();
        if (Common.client == null) {
            return;
        }
        var player = Common.client.player;
        if (player == null) {
            return;
        }
        if (player.isFallFlying() || config.alwaysDisplayHud) {
            Common.hudData.update();
        }
    }
}
