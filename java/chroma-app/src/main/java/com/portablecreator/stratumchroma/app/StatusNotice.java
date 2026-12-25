package com.portablecreator.stratumchroma.app;

import com.portablecreator.stratumchroma.services.AppState;
import javafx.geometry.Insets;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

/**
 * What the last action did (design/components/InlineNotice): "Done." / "Heads up." / "Failed." and its
 * sentence, or what is running ("Saving x.scproj…"), with Show in folder after a save or an export. In the Model preview, in the output's foot beside
 * its saves, or in row 1's bottom bar while the output is closed (design/components/ModelPreview); hidden while there is nothing to say.
 */
final class StatusNotice extends HBox {
    private final AppState st;
    private final Label lead = new Label(), text = new Label();
    private final Hyperlink folder = new Hyperlink("Show in folder");
    private final javafx.scene.control.Tooltip tip = Controls.tip(null);

    StatusNotice(AppState st) {
        super(6);
        this.st = st;
        lead.getStyleClass().add("notice-lead");
        lead.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        // One line, so it never grows the bar it sits in (the output's foot); the whole sentence is its tooltip.
        text.setMinWidth(0);
        text.setTextOverrun(javafx.scene.control.OverrunStyle.ELLIPSIS);
        text.setTooltip(tip);
        folder.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        folder.setOnAction(e -> FxPlatform.showInFolder(st.status() == null ? null : st.status().path()));
        getChildren().addAll(lead, text, folder);
        setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        setPadding(new Insets(3, 10, 3, 10));
        setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
    }

    void refresh() {
        AppState.Status s = st.status();
        setVisible(s != null);
        setManaged(s != null);
        if (s == null) return;
        getStyleClass().setAll("notice", "notice-" + s.kind());
        // progress (#231): the sentence alone ("Opening x.scproj…"), no lead word
        boolean progress = s.kind().equals("progress");
        lead.setText(progress ? "" : s.kind().equals("success") ? "Done." : s.kind().equals("warning") ? "Heads up." : "Failed.");
        lead.setVisible(!progress);
        lead.setManaged(!progress);
        text.setText(s.text());
        tip.setText(s.text());
        folder.setVisible(s.path() != null);
        folder.setManaged(s.path() != null);
        setAccessibleText(progress ? s.text() : lead.getText() + " " + s.text());
    }
}
