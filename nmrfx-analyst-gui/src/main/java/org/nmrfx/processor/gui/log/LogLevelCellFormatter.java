package org.nmrfx.processor.gui.log;

import javafx.scene.control.TableCell;
import javafx.scene.paint.Color;
import org.kordamp.ikonli.javafx.FontIcon;
import org.kordamp.ikonli.feather.*;
import org.nmrfx.utils.GUIUtils;


/**
 * Formatter for LogLevel table cells in a LogRecord Table
 */
public class LogLevelCellFormatter extends TableCell<LogRecord, LogLevel> {

    @Override
    protected void updateItem(LogLevel logLevel, boolean empty) {
        super.updateItem(logLevel, empty);
        if (empty) {
            setGraphic(null);
        } else {
            FontIcon ikon = selectIcon(logLevel);
            // Only set the graphic, as the text is not displayed
            setGraphic(ikon);
        }
    }

    /**
     * Creates a Glyph based on the provided log level.
     *
     * @param logLevel The LogLevel to use
     * @return a Glyph
     */
    public static FontIcon selectIcon(LogLevel logLevel) {
        int intValue = logLevel.ordinal();
        if (intValue <= LogLevel.ERROR.ordinal()) {
            FontIcon fontIcon = GUIUtils.createIcon(Feather.X_CIRCLE);
            fontIcon.setIconColor(Color.RED);
            return fontIcon;
        } else if (intValue <= LogLevel.WARNING.ordinal()) {
            FontIcon fontIcon = GUIUtils.createIcon(Feather.ALERT_TRIANGLE);
            fontIcon.setIconColor(Color.ORANGE);
            return fontIcon;
        } else if (intValue <= LogLevel.INFO.ordinal()) {
            FontIcon fontIcon = GUIUtils.createIcon(Feather.INFO);
            fontIcon.setIconColor(Color.DEEPSKYBLUE);
            return fontIcon;
        } else if (intValue <= LogLevel.DEBUG.ordinal()) {
            FontIcon fontIcon = GUIUtils.createIcon(Feather.ALERT_OCTAGON);
            fontIcon.setIconColor(Color.GREY);
            return fontIcon;
        } else {
            FontIcon fontIcon = GUIUtils.createIcon(Feather.MORE_HORIZONTAL);
            fontIcon.setIconColor(Color.DARKGREY);
            return fontIcon;
        }
    }
}
