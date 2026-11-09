/*
 * NMRFx Processor : A Program for Processing NMR Data
 * Copyright (C) 2004-2018 One Moon Scientific, Inc., Westfield, N.J., USA
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.nmrfx.graphicsio;

import javafx.geometry.VPos;
import javafx.scene.effect.Effect;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Paint;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.text.Font;
import javafx.scene.text.TextAlignment;
import javafx.scene.transform.Affine;
import javafx.scene.transform.NonInvertibleTransformException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.nmrfx.graphicsio.SVGPathParser.fmt;

/**
 * Writes drawing calls as SVG elements.
 * <p>
 * Shapes are written as native, editable SVG elements ({@code rect},
 * {@code ellipse}/{@code circle}, {@code line}, {@code polygon},
 * {@code polyline}, {@code path}, {@code text}) in the coordinates they were
 * drawn with. The current transform (translate, rotate, scale, transform,
 * setTransform) is written as a {@code transform} attribute, and
 * {@link #beginGroup(String, double)} writes a {@code <g>} that carries the
 * transform so the elements inside it need none.
 *
 * @author brucejohnson
 */
//TODO uncomment when core & utils are regrouped
//@PluginAPI("ring")
public class SVGGraphicsContext implements GraphicsContextInterface {

    private static final Logger log = LoggerFactory.getLogger(SVGGraphicsContext.class);
    double pageWidth = 1024;
    double pageHeight = 1024;
    XMLStreamWriter writer;
    StringBuilder pathBuilder = new StringBuilder();
    int clipIndex = 1;
    int gradientIndex = 1;

    private State state = new State();
    private final Deque<State> stateStack = new ArrayDeque<>();
    /** Transform of each open beginGroup, innermost first. */
    private final Deque<Affine> groupBases = new ArrayDeque<>();
    private final Map<Paint, String> gradientIds = new HashMap<>();
    private final Set<String> usedIds = new HashSet<>();
    private String pendingId = null;

    /**
     * Graphics state saved and restored by save() / restore().
     */
    static final class State {
        Paint fill = Color.BLACK;
        Paint stroke = Color.BLACK;
        double lineWidth = 1.0;
        double[] lineDashes = null;
        double lineDashOffset = 0.0;
        StrokeLineCap lineCap = StrokeLineCap.BUTT;
        StrokeLineJoin lineJoin = StrokeLineJoin.MITER;
        double miterLimit = 10.0;
        FillRule fillRule = FillRule.NON_ZERO;
        double globalAlpha = 1.0;
        Font font = Font.getDefault();
        TextAlignment textAlignment = TextAlignment.LEFT;
        VPos textBaseline = VPos.BASELINE;
        Affine transform = new Affine();
        /** Number of clip {@code <g>} elements opened in this state. */
        int openClipGroups = 0;

        State copy() {
            State s = new State();
            s.fill = fill;
            s.stroke = stroke;
            s.lineWidth = lineWidth;
            s.lineDashes = lineDashes == null ? null : lineDashes.clone();
            s.lineDashOffset = lineDashOffset;
            s.lineCap = lineCap;
            s.lineJoin = lineJoin;
            s.miterLimit = miterLimit;
            s.fillRule = fillRule;
            s.globalAlpha = globalAlpha;
            s.font = font;
            s.textAlignment = textAlignment;
            s.textBaseline = textBaseline;
            s.transform = transform.clone();
            s.openClipGroups = openClipGroups;
            return s;
        }
    }

    public void create(String fileName) {
        create(1024, 1024, "8.5in", "11in", fileName);
    }

    // still used by RingNMR with landcape=true is all calls
    @Deprecated(forRemoval = true)
    public void create(boolean _landscape, double width, double height, String outputWidth, String outputHeight, String fileName) {
        create(width, height, outputWidth, outputHeight, fileName);
    }

    public void create(double width, double height, String outputWidth, String outputHeight, String fileName) {
        try {
            OutputStream stream = new FileOutputStream(fileName);
            create(width, height, outputWidth, outputHeight, stream);
        } catch (FileNotFoundException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    public void create(double width, double height, String fileName) {
        try {
            OutputStream stream = new FileOutputStream(fileName);
            create(width, height, null, null, stream);
        } catch (FileNotFoundException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    public void create(double width, double height, String outputWidth, String outputHeight, OutputStream stream) {
        try {
            this.pageWidth = width;
            this.pageHeight = height;
            XMLOutputFactory factory = XMLOutputFactory.newFactory();
            try {
                writer = factory.createXMLStreamWriter(stream, "UTF-8");
            } catch (XMLStreamException ex) {
                log.warn(ex.getMessage(), ex);
            }
            writer.writeStartDocument("UTF-8", "1.0");
            writer.writeCharacters("\n");
            writer.writeStartElement("svg");

            writer.writeAttribute("baseProfile", "tiny");
            if ((outputHeight != null) && (outputWidth != null)) {
                String viewFormat = String.format(Locale.ROOT, "%.2f %.2f %.2f %.2f", 0.0, 0.0, pageWidth, pageHeight);
                writer.writeAttribute("viewBox", viewFormat);
                writer.writeAttribute("width", outputWidth);
                writer.writeAttribute("height", outputHeight);
                writer.writeAttribute("preserveAspectRatio", "xMidYMid");
            } else {
                writer.writeAttribute("width", format(pageWidth));
                writer.writeAttribute("height", format(pageHeight));
            }
            writer.writeAttribute("xmlns", "http://www.w3.org/2000/svg");

            writer.writeCharacters("\n");
        } catch (Exception ex) {
            log.warn(ex.getMessage(), ex);
        }

    }

    public void saveFile() {
        try {
            writer.writeEndDocument();
            writer.flush();
            writer.close();
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    public double getWidth() {
        return pageWidth;
    }

    public double getHeight() {
        return pageHeight;
    }

    private String format(double value) {
        return fmt(value);
    }

    public static String toRGBCode(Color color) {
        return String.format("#%02X%02X%02X",
                (int) (color.getRed() * 255),
                (int) (color.getGreen() * 255),
                (int) (color.getBlue() * 255)
        );
    }

    // ------------------------------------------------------------------
    // Transforms, ids and groups
    // ------------------------------------------------------------------

    /**
     * The current transform relative to the innermost open group, as an SVG
     * transform attribute value, or null if it is the identity.
     */
    private String relativeTransform() {
        Affine rel = state.transform.clone();
        Affine base = groupBases.peek();
        if (base != null) {
            try {
                Affine inv = base.createInverse();
                inv.append(state.transform);
                rel = inv;
            } catch (NonInvertibleTransformException ex) {
                log.warn("Group transform is not invertible; writing absolute transform");
            }
        }
        return transformText(rel);
    }

    private static String transformText(Affine t) {
        double eps = 1.0e-9;
        boolean linearIdentity = Math.abs(t.getMxx() - 1.0) < eps && Math.abs(t.getMyy() - 1.0) < eps
                && Math.abs(t.getMxy()) < eps && Math.abs(t.getMyx()) < eps;
        boolean noTranslate = Math.abs(t.getTx()) < eps && Math.abs(t.getTy()) < eps;
        if (linearIdentity && noTranslate) {
            return null;
        }
        if (linearIdentity) {
            return "translate(" + fmt(t.getTx()) + ',' + fmt(t.getTy()) + ')';
        }
        return "matrix(" + fmt(t.getMxx()) + ',' + fmt(t.getMyx()) + ','
                + fmt(t.getMxy()) + ',' + fmt(t.getMyy()) + ','
                + fmt(t.getTx()) + ',' + fmt(t.getTy()) + ')';
    }

    private String uniqueId(String raw) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sb.append(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' ? c : '_');
        }
        if (sb.isEmpty() || !(Character.isLetter(sb.charAt(0)) || sb.charAt(0) == '_')) {
            sb.insert(0, "id_");
        }
        String base = sb.toString();
        String id = base;
        int n = 2;
        while (!usedIds.add(id)) {
            id = base + "_" + n++;
        }
        return id;
    }

    /**
     * Writes the pending id and the current transform onto the element just started.
     */
    private void writeIdAndTransform() throws XMLStreamException {
        if (pendingId != null) {
            writer.writeAttribute("id", uniqueId(pendingId));
            pendingId = null;
        }
        String t = relativeTransform();
        if (t != null) {
            writer.writeAttribute("transform", t);
        }
    }

    @Override
    public void setId(String id) {
        pendingId = (id == null || id.isBlank()) ? null : id;
    }

    @Override
    public void beginGroup(String id, double opacity) {
        try {
            writer.writeStartElement("g");
            if (id != null && !id.isBlank()) {
                writer.writeAttribute("id", uniqueId(id));
            }
            String t = relativeTransform();
            if (t != null) {
                writer.writeAttribute("transform", t);
            }
            if (opacity < 1.0) {
                writer.writeAttribute("opacity", fmt(Math.max(0.0, opacity)));
            }
            writer.writeCharacters("\n");
            groupBases.push(state.transform.clone());
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void endGroup() {
        if (groupBases.isEmpty()) {
            log.warn("endGroup without beginGroup");
            return;
        }
        groupBases.pop();
        try {
            writer.writeEndElement();
            writer.writeCharacters("\n");
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    // ------------------------------------------------------------------
    // Style
    // ------------------------------------------------------------------

    private static String capName(StrokeLineCap cap) {
        return switch (cap) {
            case BUTT -> "butt";
            case ROUND -> "round";
            case SQUARE -> "square";
        };
    }

    private static String joinName(StrokeLineJoin join) {
        return switch (join) {
            case MITER -> "miter";
            case ROUND -> "round";
            case BEVEL -> "bevel";
        };
    }

    /**
     * Appends "name: value;" for a paint, plus a separate opacity property for
     * translucent colors. Gradients are written to {@code <defs>} first, so
     * this must be called before the element is started.
     */
    private void appendPaint(StringBuilder sb, String name, Paint paint) throws XMLStreamException {
        if (paint == null) {
            sb.append(name).append(": none;");
            return;
        }
        if (paint instanceof Color color) {
            sb.append(name).append(": ").append(toRGBCode(color)).append(';');
            if (color.getOpacity() < 1.0) {
                sb.append(name).append("-opacity: ").append(fmt(color.getOpacity())).append(';');
            }
        } else if (paint instanceof LinearGradient || paint instanceof RadialGradient) {
            sb.append(name).append(": url(#").append(gradientId(paint)).append(");");
        } else {
            log.warn("Paint type {} not supported in SVG; using none", paint.getClass().getSimpleName());
            sb.append(name).append(": none;");
        }
    }

    private String gradientId(Paint paint) throws XMLStreamException {
        String id = gradientIds.get(paint);
        if (id != null) {
            return id;
        }
        id = uniqueId("gradient" + gradientIndex++);
        gradientIds.put(paint, id);
        writer.writeStartElement("defs");
        if (paint instanceof LinearGradient lg) {
            writer.writeStartElement("linearGradient");
            writer.writeAttribute("id", id);
            writer.writeAttribute("x1", fmt(lg.getStartX()));
            writer.writeAttribute("y1", fmt(lg.getStartY()));
            writer.writeAttribute("x2", fmt(lg.getEndX()));
            writer.writeAttribute("y2", fmt(lg.getEndY()));
            writeGradientCommon(lg.isProportional(), lg.getCycleMethod(), lg.getStops());
        } else {
            RadialGradient rg = (RadialGradient) paint;
            writer.writeStartElement("radialGradient");
            writer.writeAttribute("id", id);
            writer.writeAttribute("cx", fmt(rg.getCenterX()));
            writer.writeAttribute("cy", fmt(rg.getCenterY()));
            writer.writeAttribute("r", fmt(rg.getRadius()));
            if (rg.getFocusDistance() != 0.0) {
                double a = Math.toRadians(rg.getFocusAngle());
                double d = rg.getFocusDistance() * rg.getRadius();
                writer.writeAttribute("fx", fmt(rg.getCenterX() + d * Math.cos(a)));
                writer.writeAttribute("fy", fmt(rg.getCenterY() + d * Math.sin(a)));
            }
            writeGradientCommon(rg.isProportional(), rg.getCycleMethod(), rg.getStops());
        }
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeCharacters("\n");
        return id;
    }

    private void writeGradientCommon(boolean proportional, CycleMethod cycle, List<Stop> stops) throws XMLStreamException {
        writer.writeAttribute("gradientUnits", proportional ? "objectBoundingBox" : "userSpaceOnUse");
        if (cycle == CycleMethod.REFLECT) {
            writer.writeAttribute("spreadMethod", "reflect");
        } else if (cycle == CycleMethod.REPEAT) {
            writer.writeAttribute("spreadMethod", "repeat");
        }
        for (Stop stop : stops) {
            writer.writeEmptyElement("stop");
            writer.writeAttribute("offset", fmt(stop.getOffset()));
            writer.writeAttribute("stop-color", toRGBCode(stop.getColor()));
            if (stop.getColor().getOpacity() < 1.0) {
                writer.writeAttribute("stop-opacity", fmt(stop.getColor().getOpacity()));
            }
        }
    }

    private void appendStroke(StringBuilder sb) throws XMLStreamException {
        appendPaint(sb, "stroke", state.stroke);
        sb.append("stroke-width: ").append(fmt(state.lineWidth)).append(';');
        if (state.lineCap != StrokeLineCap.BUTT) {
            sb.append("stroke-linecap: ").append(capName(state.lineCap)).append(';');
        }
        if (state.lineJoin != StrokeLineJoin.MITER) {
            sb.append("stroke-linejoin: ").append(joinName(state.lineJoin)).append(';');
        } else if (state.miterLimit != 4.0) {
            sb.append("stroke-miterlimit: ").append(fmt(state.miterLimit)).append(';');
        }
        if (state.lineDashes != null && state.lineDashes.length != 0) {
            sb.append("stroke-dasharray: ");
            for (int i = 0; i < state.lineDashes.length; i++) {
                sb.append(i == 0 ? "" : " ").append(fmt(state.lineDashes[i]));
            }
            sb.append(';');
            if (state.lineDashOffset != 0.0) {
                sb.append("stroke-dashoffset: ").append(fmt(state.lineDashOffset)).append(';');
            }
        }
    }

    /**
     * Builds the style attribute for a shape. Must be called before the
     * element is started because it may write gradient definitions.
     */
    private String getStyle(boolean strokeMode, boolean fillMode) throws XMLStreamException {
        StringBuilder sb = new StringBuilder();
        if (fillMode) {
            appendPaint(sb, "fill", state.fill);
            if (state.fillRule == FillRule.EVEN_ODD) {
                sb.append("fill-rule: evenodd;");
            }
        } else {
            sb.append("fill: none;");
        }
        if (strokeMode) {
            appendStroke(sb);
        } else {
            sb.append("stroke: none;");
        }
        if (state.globalAlpha < 1.0) {
            sb.append("opacity: ").append(fmt(state.globalAlpha)).append(';');
        }
        return sb.toString();
    }

    private String getTextStyle(boolean fillMode, boolean strokeMode) throws XMLStreamException {
        StringBuilder sb = new StringBuilder();
        Font f = state.font;
        String family = f.getFamily();
        if (family == null || family.equalsIgnoreCase("System")) {
            family = "sans-serif";
        } else if (family.contains(" ")) {
            family = "'" + family + "'";
        }
        sb.append("font-family: ").append(family).append(';');
        sb.append("font-size: ").append(fmt(f.getSize())).append("px;");
        String style = f.getStyle() == null ? "" : f.getStyle().toLowerCase(Locale.ROOT);
        String weight = fontWeight(style);
        if (weight != null) {
            sb.append("font-weight: ").append(weight).append(';');
        }
        if (style.contains("italic") || style.contains("oblique")) {
            sb.append("font-style: italic;");
        }
        if (fillMode) {
            appendPaint(sb, "fill", state.fill);
        } else {
            sb.append("fill: none;");
        }
        if (strokeMode) {
            appendStroke(sb);
        } else {
            sb.append("stroke: none;");
        }
        if (state.globalAlpha < 1.0) {
            sb.append("opacity: ").append(fmt(state.globalAlpha)).append(';');
        }
        return sb.toString();
    }

    private static String fontWeight(String style) {
        if (style.contains("black") || style.contains("heavy")) {
            return "900";
        } else if (style.contains("extrabold") || style.contains("extra bold")) {
            return "800";
        } else if (style.contains("semibold") || style.contains("semi bold") || style.contains("demibold")) {
            return "600";
        } else if (style.contains("bold")) {
            return "bold";
        } else if (style.contains("medium")) {
            return "500";
        } else if (style.contains("light")) {
            return "300";
        } else if (style.contains("thin")) {
            return "100";
        }
        return null;
    }

    private String getTextAnchor() {
        return switch (state.textAlignment) {
            case CENTER -> "middle";
            case RIGHT -> "end";
            default -> "start";
        };
    }

    /**
     * Vertical offset for the text baseline setting (same approximation as before).
     */
    private double getTextDY() {
        double dYf = switch (state.textBaseline) {
            case BASELINE, BOTTOM -> 0.0;
            case TOP -> 1.0;
            case CENTER -> 0.5;
        };
        return dYf * state.font.getSize();
    }

    // ------------------------------------------------------------------
    // State
    // ------------------------------------------------------------------

    @Override
    public void save() {
        stateStack.push(state.copy());
    }

    @Override
    public void restore() {
        pathBuilder.setLength(0);
        if (stateStack.isEmpty()) {
            return;
        }
        State saved = stateStack.pop();
        try {
            for (int i = saved.openClipGroups; i < state.openClipGroups; i++) {
                writer.writeEndElement();
                writer.writeCharacters("\n");
            }
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
        state = saved;
    }

    @Override
    public Affine getTransform() {
        return state.transform.clone();
    }

    @Override
    public void setTransform(Affine xform) {
        state.transform = xform == null ? new Affine() : xform.clone();
    }

    @Override
    public void transform(Affine xform) {
        state.transform.append(xform);
    }

    @Override
    public void translate(double x, double y) {
        state.transform.appendTranslation(x, y);
    }

    @Override
    public void rotate(double degrees) {
        state.transform.appendRotation(degrees);
    }

    @Override
    public void scale(double x, double y) {
        state.transform.appendScale(x, y);
    }

    @Override
    public void setEffect(Effect e) {
    }

    @Override
    public void setFill(Paint p) {
        state.fill = p;
    }

    @Override
    public Paint getFill() {
        return state.fill;
    }

    @Override
    public void setStroke(Paint p) {
        state.stroke = p;
    }

    @Override
    public Paint getStroke() {
        return state.stroke;
    }

    @Override
    public void setFont(Font f) {
        if (f != null) {
            state.font = f;
        }
    }

    @Override
    public Font getFont() {
        return state.font;
    }

    @Override
    public void setGlobalAlpha(double alpha) {
        state.globalAlpha = Math.max(0.0, Math.min(1.0, alpha));
    }

    @Override
    public void setLineCap(StrokeLineCap cap) {
        state.lineCap = cap == null ? StrokeLineCap.BUTT : cap;
    }

    @Override
    public void setLineJoin(StrokeLineJoin join) {
        state.lineJoin = join == null ? StrokeLineJoin.MITER : join;
    }

    @Override
    public void setMiterLimit(double limit) {
        state.miterLimit = limit;
    }

    @Override
    public void setLineDashes(double... dashes) {
        state.lineDashes = dashes == null ? null : dashes.clone();
    }

    @Override
    public void setLineDashOffset(double offset) {
        state.lineDashOffset = offset;
    }

    @Override
    public void setFillRule(FillRule rule) {
        state.fillRule = rule == null ? FillRule.NON_ZERO : rule;
    }

    @Override
    public void setLineWidth(double lw) {
        state.lineWidth = lw;
    }

    @Override
    public double getLineWidth() {
        return state.lineWidth;
    }

    @Override
    public void setTextAlign(TextAlignment align) {
        state.textAlignment = align;
    }

    @Override
    public void setTextBaseline(VPos baseline) {
        state.textBaseline = baseline;
    }

    // ------------------------------------------------------------------
    // Paths
    // ------------------------------------------------------------------

    @Override
    public void beginPath() {
        pathBuilder.setLength(0);
    }

    @Override
    public void moveTo(double x0, double y0) {
        pathBuilder.append('M').append(format(x0)).append(',').append(format(y0)).append(' ');
    }

    @Override
    public void lineTo(double x1, double y1) {
        pathBuilder.append('L').append(format(x1)).append(',').append(format(y1)).append(' ');
    }

    @Override
    public void bezierCurveTo(double xc1, double yc1, double xc2, double yc2, double x1, double y1) {
        pathBuilder.append('C')
                .append(format(xc1)).append(',').append(format(yc1)).append(' ')
                .append(format(xc2)).append(',').append(format(yc2)).append(' ')
                .append(format(x1)).append(',').append(format(y1)).append(' ');
    }

    @Override
    public void closePath() {
        pathBuilder.append("Z ");
    }

    @Override
    public void rect(double x, double y, double w, double h) {
        pathBuilder.append(SVGPathParser.roundRectPath(x, y, w, h, 0.0, 0.0)).append(' ');
    }

    /**
     * Appends the path data unchanged, so arcs and quadratic curves stay native.
     */
    @Override
    public void appendSVGPath(String svgPath) {
        if (svgPath != null && !svgPath.isBlank()) {
            pathBuilder.append(svgPath.trim()).append(' ');
        }
    }

    private void writePath(boolean fillMode, boolean strokeMode) {
        String d = pathBuilder.toString().trim();
        if (d.isEmpty()) {
            pendingId = null;
            return;
        }
        try {
            String style = getStyle(strokeMode, fillMode);
            writer.writeEmptyElement("path");
            writeIdAndTransform();
            writer.writeAttribute("d", d);
            writer.writeAttribute("style", style);
            writer.writeCharacters("\n");
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void fill() {
        writePath(true, false);
    }

    @Override
    public void stroke() {
        writePath(false, true);
    }

    @Override
    public void fillAndStroke() {
        writePath(true, true);
    }

    @Override
    public void clip() {
        String d = pathBuilder.toString().trim();
        if (d.isEmpty()) {
            return;
        }
        try {
            String id = uniqueId("clipPath" + clipIndex++);
            writer.writeStartElement("defs");
            writer.writeStartElement("clipPath");
            writer.writeAttribute("id", id);
            writer.writeAttribute("clipPathUnits", "userSpaceOnUse");
            writer.writeEmptyElement("path");
            String t = relativeTransform();
            if (t != null) {
                writer.writeAttribute("transform", t);
            }
            writer.writeAttribute("d", d);
            if (state.fillRule == FillRule.EVEN_ODD) {
                writer.writeAttribute("clip-rule", "evenodd");
            }
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeCharacters("\n");
            writer.writeStartElement("g");
            writer.writeAttribute("clip-path", "url(#" + id + ")");
            writer.writeCharacters("\n");
            state.openClipGroups++;
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void clearRect(double x, double y, double w, double h) {
        throw new UnsupportedOperationException("Not supported yet.");
    }

    // ------------------------------------------------------------------
    // Native shapes
    // ------------------------------------------------------------------

    @Override
    public void drawRect(double x, double y, double w, double h, double arcWidth, double arcHeight,
                         boolean fillMode, boolean strokeMode) {
        if (w < 0.0 || h < 0.0 || (!fillMode && !strokeMode)) {
            pendingId = null;
            return;
        }
        try {
            String style = getStyle(strokeMode, fillMode);
            writer.writeEmptyElement("rect");
            writeIdAndTransform();
            writer.writeAttribute("x", format(x));
            writer.writeAttribute("y", format(y));
            writer.writeAttribute("width", format(w));
            writer.writeAttribute("height", format(h));
            if (arcWidth > 0.0 && arcHeight > 0.0) {
                writer.writeAttribute("rx", format(Math.min(arcWidth / 2.0, w / 2.0)));
                writer.writeAttribute("ry", format(Math.min(arcHeight / 2.0, h / 2.0)));
            }
            writer.writeAttribute("style", style);
            writer.writeCharacters("\n");
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void fillRect(double x, double y, double w, double h) {
        drawRect(x, y, w, h, 0.0, 0.0, true, false);
    }

    @Override
    public void strokeRect(double x, double y, double w, double h) {
        drawRect(x, y, w, h, 0.0, 0.0, false, true);
    }

    public void doRect(double x, double y, double w, double h, boolean strokeMode, boolean fillMode) {
        drawRect(x, y, w, h, 0.0, 0.0, fillMode, strokeMode);
    }

    @Override
    public void drawOval(double x, double y, double w, double h, boolean fillMode, boolean strokeMode) {
        if (w < 0.0 || h < 0.0 || (!fillMode && !strokeMode)) {
            pendingId = null;
            return;
        }
        double rx = w / 2.0;
        double ry = h / 2.0;
        try {
            String style = getStyle(strokeMode, fillMode);
            boolean circle = Math.abs(rx - ry) < 1.0e-9;
            writer.writeEmptyElement(circle ? "circle" : "ellipse");
            writeIdAndTransform();
            writer.writeAttribute("cx", format(x + rx));
            writer.writeAttribute("cy", format(y + ry));
            if (circle) {
                writer.writeAttribute("r", format(rx));
            } else {
                writer.writeAttribute("rx", format(rx));
                writer.writeAttribute("ry", format(ry));
            }
            writer.writeAttribute("style", style);
            writer.writeCharacters("\n");
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void fillOval(double x, double y, double w, double h) {
        drawOval(x, y, w, h, true, false);
    }

    @Override
    public void strokeOval(double x, double y, double w, double h) {
        drawOval(x, y, w, h, false, true);
    }

    public void doOval(double x, double y, double dW, double dH, boolean strokeMode, boolean fillMode) {
        drawOval(x, y, dW, dH, fillMode, strokeMode);
    }

    @Override
    public void strokeLine(double x1, double y1, double x2, double y2) {
        try {
            String style = getStyle(true, false);
            writer.writeEmptyElement("line");
            writeIdAndTransform();
            writer.writeAttribute("x1", format(x1));
            writer.writeAttribute("y1", format(y1));
            writer.writeAttribute("x2", format(x2));
            writer.writeAttribute("y2", format(y2));
            writer.writeAttribute("style", style);
            writer.writeCharacters("\n");
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void drawPolygon(double[] xPoints, double[] yPoints, int nPoints, boolean closed,
                            boolean fillMode, boolean strokeMode) {
        if (nPoints <= 0 || (!fillMode && !strokeMode)) {
            pendingId = null;
            return;
        }
        StringBuilder points = new StringBuilder();
        for (int i = 0; i < nPoints; i++) {
            if (i > 0) {
                points.append(' ');
            }
            points.append(format(xPoints[i])).append(',').append(format(yPoints[i]));
        }
        try {
            String style = getStyle(strokeMode, fillMode);
            writer.writeEmptyElement(closed ? "polygon" : "polyline");
            writeIdAndTransform();
            writer.writeAttribute("points", points.toString());
            writer.writeAttribute("style", style);
            writer.writeCharacters("\n");
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void fillPolygon(double[] xPoints, double[] yPoints, int nPoints) {
        drawPolygon(xPoints, yPoints, nPoints, true, true, false);
    }

    @Override
    public void strokePolygon(double[] xPoints, double[] yPoints, int nPoints) {
        drawPolygon(xPoints, yPoints, nPoints, true, false, true);
    }

    @Override
    public void strokePolyline(double[] xPoints, double[] yPoints, int nPoints) {
        drawPolygon(xPoints, yPoints, nPoints, false, false, true);
    }

    // ------------------------------------------------------------------
    // Text
    // ------------------------------------------------------------------

    @Override
    public void drawText(String text, double x, double y, boolean fillMode, boolean strokeMode) {
        if (text == null || (!fillMode && !strokeMode)) {
            pendingId = null;
            return;
        }
        try {
            String style = getTextStyle(fillMode, strokeMode);
            writer.writeStartElement("text");
            writeIdAndTransform();
            writer.writeAttribute("x", format(x));
            writer.writeAttribute("y", format(y));
            double dy = getTextDY();
            if (dy != 0.0) {
                writer.writeAttribute("dy", format(dy));
            }
            if (state.textAlignment == TextAlignment.CENTER || state.textAlignment == TextAlignment.RIGHT) {
                writer.writeAttribute("text-anchor", getTextAnchor());
            }
            if (text.startsWith(" ") || text.endsWith(" ") || text.contains("  ")) {
                writer.writeAttribute("xml:space", "preserve");
            }
            writer.writeAttribute("style", style);
            writer.writeCharacters(text);
            writer.writeEndElement();
            writer.writeCharacters("\n");
        } catch (XMLStreamException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void fillText(String text, double x, double y) {
        drawText(text, x, y, true, false);
    }

    @Override
    public void strokeText(String text, double x, double y) {
        drawText(text, x, y, false, true);
    }
}
