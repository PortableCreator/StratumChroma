package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.core.Js;
import com.portablecreator.stratumchroma.services.AppState;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

import static com.portablecreator.stratumchroma.app.Shell.grow;

/** The design's Slider and NumberField (design/components), as the panels use them. */
final class Controls {
    private Controls() {}

    /** A labelled slider: each step is an edit, a drag one undo burst (#28) that settles on release (#118). */
    static final class SliderRow extends VBox {
        final Slider slider;
        private final Label value = new Label();
        private final DoubleFunction<String> format;
        private final double step;
        private boolean syncing;

        SliderRow(AppState st, String label, double min, double max, double step, double v, DoubleFunction<String> format, DoubleConsumer set) {
            super(8);
            this.format = format;
            this.step = step;
            slider = new Slider(min, max, v);
            value.getStyleClass().add("t-value");
            value.setText(format.apply(v));
            slider.valueProperty().addListener((o, a, b) -> {
                double now = snap(b.doubleValue()), was = snap(a.doubleValue());
                value.setText(format.apply(now));
                if (now != was && !syncing) set.accept(now);
            });
            slider.setOnMousePressed(e -> st.setSliding(true));
            slider.setOnMouseReleased(e -> st.setSliding(false));
            getChildren().addAll(new HBox(new Label(label), grow(), value), slider);
        }

        // Rounded again, so 0.05 steps read 0.15, not 0.15000000000000002.
        private double snap(double v) { return Math.round(Math.round(v / step) * step * 1e6) / 1e6; }

        /** Follows the state without counting as an edit; a drag in progress keeps its own value. */
        void set(double v) {
            if (slider.isValueChanging() || slider.isPressed() || snap(slider.getValue()) == v) return;
            syncing = true;
            slider.setValue(v);
            value.setText(format.apply(v));
            syncing = false;
        }
    }

    /**
     * A help button beside a slider's label (design/components/HelpTip, #120): the explanation floats
     * over the layout on hover or focus, so nothing moves under a drag. `text` is read each time it shows.
     */
    static void help(SliderRow row, String label, java.util.function.Supplier<String> text) {
        javafx.scene.control.Label q = new javafx.scene.control.Label(null, Icons.of(Icons.HELP));
        q.getStyleClass().add("help");
        q.setFocusTraversable(true);
        javafx.scene.control.Tooltip tip = new javafx.scene.control.Tooltip();
        tip.setWrapText(true);
        tip.setMaxWidth(240);
        tip.setShowDelay(javafx.util.Duration.millis(Tokens.HELP_DELAY));
        tip.setOnShowing(e -> tip.setText(text.get()));
        q.setTooltip(tip);
        q.setAccessibleText("About " + label);
        HBox head = (HBox) row.getChildren().get(0);
        head.getChildren().add(1, q);
        head.setSpacing(4);
        head.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
    }

    /** Every tooltip but HelpTip's (#235): it shows after `tip-delay`, not JavaFX's 1 s. */
    static javafx.scene.control.Tooltip tip(String text) {
        javafx.scene.control.Tooltip t = new javafx.scene.control.Tooltip(text);
        t.setShowDelay(javafx.util.Duration.millis(Tokens.TIP_DELAY));
        return t;
    }

    static DoubleFunction<String> unit(String unit) { return v -> Js.str(v) + unit; }

    /** A number field that commits a valid value on Enter or leaving it; an invalid entry commits nothing (#87). */
    static final class NumberField extends TextField {
        private double shown = Double.NaN;

        NumberField(double v, DoubleConsumer commit) {
            set(v);
            getStyleClass().add("t-value");
            setPrefColumnCount(5);
            Runnable go = () -> {
                try {
                    double n = Double.parseDouble(getText().trim());
                    if (Double.isFinite(n) && n != shown) { shown = n; commit.accept(n); }
                } catch (NumberFormatException ignored) {
                    set(shown);
                }
            };
            setOnAction(e -> go.run());
            focusedProperty().addListener((o, a, f) -> { if (!f) go.run(); });
        }

        /** Follows the state, except while it is being typed in: focus alone is not typing, or the old text
         *  stayed and was committed on the next blur (a save dialog taking the focus resized the model). */
        void set(double v) {
            boolean typing = isFocused() && !getText().equals(Js.str(shown));
            shown = v;
            if (!typing && !getText().equals(Js.str(v))) setText(Js.str(v));
        }
    }
}
