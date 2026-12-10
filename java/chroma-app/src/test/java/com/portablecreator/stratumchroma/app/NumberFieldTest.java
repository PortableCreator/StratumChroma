package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.app.Controls.NumberField;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** A field the state updates while it has focus commits nothing when it loses it: an export's save dialog
 *  took the focus and the Height field wrote back the height it showed before, resizing the model. */
class NumberFieldTest {
    @Test
    void anUntypedFieldCommitsNothingOnBlur() throws Exception {
        try { Platform.startup(() -> {}); } catch (IllegalStateException alreadyRunning) {
        } catch (RuntimeException noDisplay) { // a Linux build without X: nothing to show a window on
            assumeTrue(false, "JavaFX can't start here: " + noDisplay.getMessage());
        }
        CompletableFuture<List<Object>> out = new CompletableFuture<>();
        Platform.runLater(() -> {
            List<Object> r = new ArrayList<>();
            NumberField h = new NumberField(80, r::add);
            Button other = new Button("Save 3MF");
            Stage stage = new Stage();
            stage.setScene(new Scene(new VBox(h, other)));
            stage.show();
            h.requestFocus();
            r.add(h.isFocused());
            h.set(63.27);          // a run changed it while it had focus; nothing was typed
            other.requestFocus();  // the blur
            h.set(63.27);
            r.add(h.getText());
            stage.close();
            out.complete(r);
        });
        List<Object> r = out.get(10, TimeUnit.SECONDS);
        assumeTrue((Boolean) r.get(0), "the window could not take focus here");
        assertEquals(List.of(true, "63.27"), r);
    }
}
