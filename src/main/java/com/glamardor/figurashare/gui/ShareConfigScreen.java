package com.glamardor.figurashare.gui;

import com.glamardor.figurashare.FiguraShareClient;
import com.glamardor.figurashare.ShareConfig;
import com.glamardor.figurashare.channel.ChannelService;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * Настройки в общем стиле: фон не затемняется, всё в одном списке с категориями,
 * значения применяются сразу, кнопки сохранения нет.
 */
public class ShareConfigScreen extends Screen {

    private static final int ROW_WIDTH = 310;

    private final Screen parent;
    private final ShareConfig config;

    private OptionList list;
    private EditBox search;
    private String filter = "";

    public ShareConfigScreen(@Nullable Screen parent, ShareConfig config) {
        super(Component.translatable("figurashare.config.title"));
        this.parent = parent;
        this.config = config;
    }

    /** Фон остаётся прозрачным: экран открывают прямо в игре, и мир за ним лучше видеть. */
    @Override
    public void extractBackground(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
    }

    @Override
    protected void init() {
        search = new EditBox(this.font, this.width / 2 - ROW_WIDTH / 2, 30, ROW_WIDTH, 18,
                Component.translatable("figurashare.search"));
        search.setHint(Component.translatable("figurashare.search").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        search.setValue(filter);
        search.setResponder(value -> {
            filter = value;
            rebuild();
        });
        addRenderableWidget(search);

        list = new OptionList(this.minecraft, this.width, this.height - 110, 54, 25);
        addRenderableWidget(list);
        rebuild();

        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
                .bounds(this.width / 2 - 100, this.height - 32, 200, 20).build());
    }

    private void rebuild() {
        list.clear();
        ChannelService service = FiguraShareClient.service();

        section("channel");
        option("receive", toggle("receive", () -> config.receive, value -> config.receive = value));
        option("poll", slider("poll", config.pollSeconds, 5, 120,
                value -> config.pollSeconds = Math.round(value),
                value -> Component.translatable("figurashare.unit.seconds", Math.round(value))));
        option("local_folder", textField("local_folder", config.localFolder, value -> config.localFolder = value));

        section("publish");
        option("publish", toggle("publish", () -> config.publish, value -> config.publish = value));
        option("bridge", toggle("bridge", () -> config.bridge, value -> config.bridge = value));
        option("bridge_period", slider("bridge_period", config.bridgeSeconds, 15, 300,
                value -> config.bridgeSeconds = Math.round(value),
                value -> Component.translatable("figurashare.unit.seconds", Math.round(value))));

        section("safety");
        option("warn_key_change", toggle("warn_key_change",
                () -> config.warnOnKeyChange, value -> config.warnOnKeyChange = value));

        if (service != null) {
            section("actions");
            option("sync_now", button("sync_now", () -> service.syncNow()));
            option("publish_now", button("publish_now", () -> service.publishNow()));
            // сброса ключа здесь нет намеренно: это редкое действие с последствиями,
            // и оно не должно быть кнопкой в двух кликах от любого игрока
        }
    }

    private boolean matches(String key) {
        if (filter.isBlank())
            return true;
        String needle = filter.toLowerCase(Locale.ROOT);
        String label = Component.translatable("figurashare.option." + key).getString().toLowerCase(Locale.ROOT);
        return label.contains(needle) || key.contains(needle);
    }

    /** Заголовок категории появляется, только если под ним что-то осталось после поиска. */
    private String pendingSection;

    private void section(String key) {
        pendingSection = key;
    }

    private void option(String key, AbstractWidget widget) {
        if (!matches(key))
            return;
        if (pendingSection != null) {
            list.addHeader(Component.translatable("figurashare.category." + pendingSection));
            pendingSection = null;
        }
        list.addWidget(widget);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        super.extractRenderState(context, mouseX, mouseY, delta);
        context.centeredText(this.font, this.title, this.width / 2, 14, 0xFFFFFFFF);

        ChannelService service = FiguraShareClient.service();
        if (service != null) {
            int y = this.height - 56;
            for (String line : service.statusShort().split("\n")) {
                context.centeredText(this.font, Component.literal(line),
                        this.width / 2, y, 0xFFA0A0A0);
                y += 10;
                if (y > this.height - 36)
                    break;
            }
        }
    }

    @Override
    public void onClose() {
        config.save();
        if (this.minecraft != null)
            this.minecraft.gui.setScreen(parent);
    }

    // -- виджеты -- //

    private AbstractWidget toggle(String key, Supplier<Boolean> getter, Consumer<Boolean> setter) {
        return cycle(key, () -> getter.get() ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF, () -> setter.accept(!getter.get()));
    }

    private AbstractWidget button(String key, Runnable action) {
        Button widget = Button.builder(Component.translatable("figurashare.option." + key), b -> action.run())
                .bounds(0, 0, ROW_WIDTH, 20).build();
        widget.setTooltip(Tooltip.create(Component.translatable("figurashare.option." + key + ".tooltip")));
        return widget;
    }

    private AbstractWidget cycle(String key, Supplier<Component> value, Runnable onClick) {
        Button widget = Button.builder(label(key, value.get()), b -> {
            onClick.run();
            b.setMessage(label(key, value.get()));
        }).bounds(0, 0, ROW_WIDTH, 20).build();
        widget.setTooltip(Tooltip.create(Component.translatable("figurashare.option." + key + ".tooltip")));
        return widget;
    }

    private AbstractWidget textField(String key, String current, Consumer<String> setter) {
        EditBox field = new EditBox(this.font, 0, 0, ROW_WIDTH, 20,
                Component.translatable("figurashare.option." + key));
        field.setMaxLength(256);
        field.setValue(current);
        field.setResponder(setter);
        field.setTooltip(Tooltip.create(Component.translatable("figurashare.option." + key + ".tooltip")));
        return field;
    }

    private AbstractWidget slider(String key, float current, float min, float max,
                                   Consumer<Float> setter, Function<Float, Component> display) {
        return new OptionSlider(key, current, min, max, setter, display);
    }

    private static Component label(String key, Component value) {
        return Component.translatable("figurashare.option." + key).append(": ").append(value);
    }

    private static class OptionSlider extends AbstractSliderButton {

        private final String key;
        private final float min;
        private final float max;
        private final Consumer<Float> setter;
        private final Function<Float, Component> display;

        OptionSlider(String key, float current, float min, float max,
                     Consumer<Float> setter, Function<Float, Component> display) {
            super(0, 0, ROW_WIDTH, 20, Component.empty(), Mth.clamp((current - min) / (max - min), 0f, 1f));
            this.key = key;
            this.min = min;
            this.max = max;
            this.setter = setter;
            this.display = display;
            setTooltip(Tooltip.create(Component.translatable("figurashare.option." + key + ".tooltip")));
            updateMessage();
        }

        private float currentValue() {
            return min + (float) this.value * (max - min);
        }

        @Override
        protected void updateMessage() {
            setMessage(label(key, display.apply(currentValue())));
        }

        @Override
        protected void applyValue() {
            setter.accept(currentValue());
        }
    }

    // -- список -- //

    private static class OptionList extends ContainerObjectSelectionList<OptionList.Entry> {

        OptionList(Minecraft client, int width, int height, int y, int itemHeight) {
            super(client, width, height, y, itemHeight);
        }

        void addWidget(AbstractWidget widget) {
            addEntry(new WidgetEntry(widget));
        }

        void addHeader(Component text) {
            addEntry(new HeaderEntry(text));
        }

        void clear() {
            clearEntries();
        }

        @Override
        public int getRowWidth() {
            return ROW_WIDTH;
        }

        abstract static class Entry extends ContainerObjectSelectionList.Entry<com.glamardor.figurashare.gui.ShareConfigScreen.OptionList.Entry> {
        }

        static class WidgetEntry extends com.glamardor.figurashare.gui.ShareConfigScreen.OptionList.Entry {

            private final AbstractWidget widget;

            WidgetEntry(AbstractWidget widget) {
                this.widget = widget;
            }

            @Override
            public void extractContent(GuiGraphicsExtractor context, int mouseX, int mouseY, boolean hovered, float tickDelta) {
                widget.setX(getContentX());
                widget.setY(getContentY());
                widget.setWidth(getContentWidth());
                widget.extractRenderState(context, mouseX, mouseY, tickDelta);
            }

            @Override
            public List<? extends GuiEventListener> children() {
                return List.of(widget);
            }

            @Override
            public List<? extends NarratableEntry> narratables() {
                return List.of(widget);
            }
        }

        static class HeaderEntry extends com.glamardor.figurashare.gui.ShareConfigScreen.OptionList.Entry {

            private final Component text;

            HeaderEntry(Component text) {
                this.text = text;
            }

            @Override
            public void extractContent(GuiGraphicsExtractor context, int mouseX, int mouseY, boolean hovered, float tickDelta) {
                Minecraft client = Minecraft.getInstance();
                context.centeredText(client.font, text,
                        getContentXMiddle(), getContentY() + 8, 0xFFE0C070);
            }

            @Override
            public List<? extends GuiEventListener> children() {
                return List.of();
            }

            @Override
            public List<? extends NarratableEntry> narratables() {
                return List.of();
            }
        }
    }

}
