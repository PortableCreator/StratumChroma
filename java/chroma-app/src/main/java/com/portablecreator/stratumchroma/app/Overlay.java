package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static com.portablecreator.stratumchroma.app.Shell.grow;

/**
 * The layer over the window that holds the tour (#62) and, above it, the question dialog
 * (design/components/Dialog, #70). It takes no click itself: only what is shown on it does.
 */
final class Overlay extends StackPane {
    /** The tour's layer, under the dialog. */
    final Pane tourLayer = new Pane();

    Overlay() {
        setPickOnBounds(false);
        tourLayer.setPickOnBounds(false);
        getChildren().add(tourLayer);
    }

    /**
     * A question the app must have answered (#70): the scrim takes every click, focus starts on the
     * primary (last) button and stays in the dialog (#93), Esc is Cancel. One at a time: AppState answers
     * a second question Cancel while one is open.
     */
    CompletableFuture<String> ask(AppState.Question q) {
        CompletableFuture<String> answer = new CompletableFuture<>();
        Region scrim = new Region();
        scrim.getStyleClass().add("dialog-scrim");
        Label title = new Label(q.title());
        title.getStyleClass().add("dialog-title");
        title.setWrapText(true);
        Label body = new Label(q.body());
        body.setWrapText(true);
        List<Button> buttons = new ArrayList<>();
        for (AppState.Action a : q.actions()) buttons.add(new Button(a.label()));
        Button primary = buttons.getLast();
        primary.getStyleClass().add("primary");
        HBox foot = new HBox(8);
        foot.getChildren().add(grow());
        foot.getChildren().addAll(buttons);
        foot.setAlignment(Pos.CENTER_RIGHT);
        VBox card = new VBox(12, title, body, foot);
        card.getStyleClass().add("dialog");
        card.setPadding(new Insets(24));
        card.setMaxSize(400, Region.USE_PREF_SIZE);
        card.maxWidthProperty().bind(widthProperty().subtract(32).map(w -> Math.min(400, w.doubleValue())));
        card.setAccessibleRole(javafx.scene.AccessibleRole.DIALOG);
        card.setAccessibleText(q.title() + ". " + q.body());
        StackPane layer = new StackPane(scrim, card);
        Node before = getScene() == null ? null : getScene().getFocusOwner();

        Runnable[] close = new Runnable[1];
        javafx.beans.value.ChangeListener<Node> keepFocus = (o, a, now) -> {
            // Focus that reaches the app behind is pulled back (#93).
            if (now != null && !isInside(now, card)) Platform.runLater(primary::requestFocus);
        };
        close[0] = () -> {
            getScene().focusOwnerProperty().removeListener(keepFocus);
            getChildren().remove(layer);
            if (before != null) before.requestFocus();
        };
        for (int i = 0; i < buttons.size(); i++) {
            String id = q.actions().get(i).id();
            buttons.get(i).setOnAction(e -> { close[0].run(); answer.complete(id); });
        }
        layer.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) { e.consume(); close[0].run(); answer.complete("cancel"); }
        });
        getChildren().add(layer);
        getScene().focusOwnerProperty().addListener(keepFocus);
        primary.requestFocus();
        return answer;
    }

    static boolean isInside(Node n, Node root) {
        for (Node p = n; p != null; p = p.getParent()) if (p == root) return true;
        return false;
    }
}
