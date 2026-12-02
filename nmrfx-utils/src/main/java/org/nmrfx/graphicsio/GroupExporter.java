/*
 * NMRFx Processor : A Program for Processing NMR Data
 * Copyright (C) 2004-2026 One Moon Scientific, Inc., Westfield, N.J., USA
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

import javafx.geometry.Insets;
import javafx.geometry.VPos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.SubScene;
import javafx.scene.canvas.Canvas;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.Border;
import javafx.scene.layout.BorderStroke;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.paint.ImagePattern;
import javafx.scene.paint.Paint;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcTo;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Circle;
import javafx.scene.shape.ClosePath;
import javafx.scene.shape.CubicCurve;
import javafx.scene.shape.CubicCurveTo;
import javafx.scene.shape.Ellipse;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.HLineTo;
import javafx.scene.shape.Line;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.scene.shape.PathElement;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Polyline;
import javafx.scene.shape.QuadCurve;
import javafx.scene.shape.QuadCurveTo;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.Shape;
import javafx.scene.shape.Shape3D;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.shape.StrokeType;
import javafx.scene.shape.VLineTo;
import javafx.scene.text.Text;
import javafx.scene.text.TextAlignment;
import javafx.scene.text.TextFlow;
import javafx.scene.transform.Affine;
import javafx.scene.transform.Transform;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.nmrfx.graphicsio.SVGPathParser.fmt;

/**
 * Exports the shapes in a JavaFX scene-graph subtree (typically a
 * {@link javafx.scene.Group}) to a {@link GraphicsContextInterface}.
 * <p>
 * The structure of the scene graph is kept:
 * <ul>
 * <li>Every {@link Parent} (Group, StackPane, any Pane, a Control's skin) becomes
 * a group ({@link GraphicsContextInterface#beginGroup}) carrying the node's
 * local transform (layout position, translate, rotate, scale, transforms) and
 * opacity. In SVG this is a {@code <g transform=...>}.</li>
 * <li>Every shape is drawn in its own local coordinates with the matching
 * primitive: Rectangle → drawRect, Circle/Ellipse → drawOval, Line →
 * strokeLine, Polygon/Polyline → drawPolygon, Text → drawText, and Path,
 * SVGPath, Arc, QuadCurve, CubicCurve → appendSVGPath. In SVG these become
 * {@code rect}, {@code circle}/{@code ellipse}, {@code line},
 * {@code polygon}/{@code polyline}, {@code text} and {@code path}.</li>
 * <li>Node ids become element ids.</li>
 * </ul>
 * Call {@link #export(Node)} on the JavaFX Application Thread. Anything that
 * could not be exported exactly is listed by {@link #getWarnings()}.
 *
 * <pre>
 * SVGGraphicsContext svgGC = new SVGGraphicsContext();
 * svgGC.create(width, height, fileName);
 * GroupExporter exporter = new GroupExporter(svgGC);
 * exporter.export(group);
 * svgGC.saveFile();
 * </pre>
 */
public class GroupExporter {

    private final GraphicsContextInterface gc;
    private final Set<String> warnings = new LinkedHashSet<>();
    private boolean exportRegionBackgrounds = false;
    private boolean exportClips = true;
    private boolean layoutBeforeExport = true;

    public GroupExporter(GraphicsContextInterface gc) {
        this.gc = gc;
    }

    /**
     * If true, background fills and border strokes of {@link Region}s
     * (StackPane, Pane, controls, ...) are exported as rectangles. Default false.
     */
    public void setExportRegionBackgrounds(boolean state) {
        exportRegionBackgrounds = state;
    }

    /**
     * If true (default), a node clip that is a Shape is applied with
     * {@link GraphicsContextInterface#clip()}.
     */
    public void setExportClips(boolean state) {
        exportClips = state;
    }

    /**
     * If true (default), applyCss() and layout() are run on the root first so
     * StackPane and other layout panes have positioned their children.
     */
    public void setLayoutBeforeExport(boolean state) {
        layoutBeforeExport = state;
    }

    /**
     * Features that were skipped or approximated in the last export.
     */
    public List<String> getWarnings() {
        return Collections.unmodifiableList(new ArrayList<>(warnings));
    }

    /**
     * Exports the root and its descendants in the root's local coordinates (the
     * root's own transforms are not applied).
     */
    public void export(Node root) {
        export(root, new Affine());
    }

    /**
     * Exports the root and its descendants, with rootTransform applied to the
     * root's local coordinates (e.g. to move the content's bounds to the origin).
     */
    public void export(Node root, Transform rootTransform) {
        warnings.clear();
        if (layoutBeforeExport) {
            root.applyCss();
            if (root instanceof Parent parent) {
                parent.layout();
            }
        }
        gc.save();
        gc.setScaleLineWidths(true);   // stroke widths scale with the drawing, as in JavaFX
        gc.transform(new Affine(rootTransform));
        exportNode(root, true);
        gc.restore();
    }

    // ------------------------------------------------------------------
    // Tree walk
    // ------------------------------------------------------------------

    private void exportNode(Node node, boolean isRoot) {
        if (!node.isVisible() || node.getOpacity() <= 0.0) {
            return;
        }
        if (node.getEffect() != null) {
            warn("Effects are ignored (e.g. " + node.getEffect().getClass().getSimpleName() + ")");
        }
        if (node.getBlendMode() != null) {
            warn("Blend modes are ignored");
        }
        if (node instanceof Shape3D) {
            warn("3D shapes (Box, Cylinder, Sphere, MeshView) are not exported");
            return;
        } else if (node instanceof ImageView) {
            warn("ImageView nodes are not exported (the interface has no image drawing)");
            return;
        } else if (node instanceof Canvas) {
            warn("Canvas nodes are not exported (their content is a bitmap)");
            return;
        } else if (node instanceof SubScene) {
            warn("SubScene nodes are not exported");
            return;
        }

        gc.save();
        try {
            if (!isRoot) {
                gc.transform(new Affine(node.getLocalToParentTransform()));
            }
            applyClip(node);
            if (node instanceof Shape shape) {
                gc.setGlobalAlpha(node.getOpacity());
                exportShape(shape);
            } else {
                gc.beginGroup(node.getId(), node.getOpacity());
                if (node instanceof Region region && exportRegionBackgrounds) {
                    exportRegion(region);
                }
                if (node instanceof Parent parent) {
                    for (Node child : parent.getChildrenUnmodifiable()) {
                        exportNode(child, false);
                    }
                }
                gc.endGroup();
            }
        } finally {
            gc.restore();
        }
    }

    private void applyClip(Node node) {
        Node clip = node.getClip();
        if (clip == null) {
            return;
        }
        if (!exportClips) {
            warn("Node clips are ignored (enable with setExportClips(true))");
            return;
        }
        if (!(clip instanceof Shape clipShape) || clip instanceof Text) {
            warn("Only non-Text Shape clips are supported; other clips are ignored");
            return;
        }
        String d = pathData(clipShape);
        if (d == null) {
            return;
        }
        // The clip node has its own transform relative to the clipped node.
        // Map its geometry into the clipped node's coordinates so the clip can
        // stay in effect after this call.
        gc.beginPath();
        try {
            SVGPathParser.emit(d, new Affine(clip.getLocalToParentTransform()), gc);
        } catch (IllegalArgumentException iaE) {
            warn("Clip path could not be parsed: " + iaE.getMessage());
            return;
        }
        gc.clip();
    }

    // ------------------------------------------------------------------
    // Shapes
    // ------------------------------------------------------------------

    private void exportShape(Shape shape) {
        if (shape instanceof Text text) {
            exportText(text);
            return;
        }
        Paint fillPaint = usablePaint(shape.getFill());
        Paint strokePaint = shape.getStrokeWidth() > 0.0 ? usablePaint(shape.getStroke()) : null;
        boolean doFill = fillPaint != null;
        boolean doStroke = strokePaint != null;
        if (shape instanceof Line) {
            doFill = false;     // JavaFX never fills a Line
        }
        if (!doFill && !doStroke) {
            return;
        }
        if (doFill) {
            gc.setFill(fillPaint);
            gc.setFillRule(fillRuleOf(shape));
        }
        if (doStroke) {
            applyStroke(shape, strokePaint);
        }
        gc.setId(shape.getId());

        switch (shape) {
            case Rectangle r ->
                    gc.drawRect(r.getX(), r.getY(), r.getWidth(), r.getHeight(), r.getArcWidth(), r.getArcHeight(),
                            doFill, doStroke);
            case Circle c -> {
                double rad = c.getRadius();
                gc.drawOval(c.getCenterX() - rad, c.getCenterY() - rad, 2.0 * rad, 2.0 * rad, doFill, doStroke);
            }
            case Ellipse e ->
                    gc.drawOval(e.getCenterX() - e.getRadiusX(), e.getCenterY() - e.getRadiusY(),
                            2.0 * e.getRadiusX(), 2.0 * e.getRadiusY(), doFill, doStroke);
            case Line l -> gc.strokeLine(l.getStartX(), l.getStartY(), l.getEndX(), l.getEndY());
            case Polygon p -> polygon(p.getPoints(), true, doFill, doStroke);
            case Polyline p -> polygon(p.getPoints(), false, doFill, doStroke);
            default -> {
                String d = pathData(shape);
                if (d == null || d.isEmpty()) {
                    gc.setId(null);
                    return;
                }
                gc.beginPath();
                try {
                    gc.appendSVGPath(d);
                } catch (IllegalArgumentException iaE) {
                    warn("Path data could not be fully parsed: " + iaE.getMessage());
                }
                gc.paintPath(doFill, doStroke);
            }
        }
    }

    private void applyStroke(Shape shape, Paint strokePaint) {
        if (shape.getStrokeType() != StrokeType.CENTERED) {
            warn("StrokeType INSIDE/OUTSIDE is drawn as CENTERED (SVG and PDF have no stroke alignment)");
        }
        gc.setStroke(strokePaint);
        gc.setLineWidth(shape.getStrokeWidth());
        gc.setLineCap(shape.getStrokeLineCap() == null ? StrokeLineCap.SQUARE : shape.getStrokeLineCap());
        gc.setLineJoin(shape.getStrokeLineJoin() == null ? StrokeLineJoin.MITER : shape.getStrokeLineJoin());
        gc.setMiterLimit(shape.getStrokeMiterLimit());
        List<Double> dashList = shape.getStrokeDashArray();
        if (dashList != null && !dashList.isEmpty()) {
            double[] dashes = new double[dashList.size()];
            for (int i = 0; i < dashes.length; i++) {
                dashes[i] = dashList.get(i);
            }
            gc.setLineDashes(dashes);
            gc.setLineDashOffset(shape.getStrokeDashOffset());
        } else {
            gc.setLineDashes((double[]) null);
        }
    }

    private void polygon(List<Double> pts, boolean closed, boolean doFill, boolean doStroke) {
        int n = pts.size() / 2;
        if (n == 0) {
            gc.setId(null);
            return;
        }
        double[] xs = new double[n];
        double[] ys = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = pts.get(2 * i);
            ys[i] = pts.get(2 * i + 1);
        }
        gc.drawPolygon(xs, ys, n, closed, doFill, doStroke);
    }

    private static FillRule fillRuleOf(Shape shape) {
        if (shape instanceof Path p) {
            return p.getFillRule();
        } else if (shape instanceof SVGPath p) {
            return p.getFillRule();
        }
        return FillRule.NON_ZERO;
    }

    /**
     * SVG path data for a shape in its local coordinates, or null if the shape
     * type is not supported.
     */
    private String pathData(Shape shape) {
        return switch (shape) {
            case Rectangle r -> SVGPathParser.roundRectPath(r.getX(), r.getY(), r.getWidth(), r.getHeight(),
                    r.getArcWidth() / 2.0, r.getArcHeight() / 2.0);
            case Circle c -> SVGPathParser.ellipsePath(c.getCenterX(), c.getCenterY(), c.getRadius(), c.getRadius());
            case Ellipse e -> SVGPathParser.ellipsePath(e.getCenterX(), e.getCenterY(), e.getRadiusX(), e.getRadiusY());
            case Line l -> "M" + pt(l.getStartX(), l.getStartY()) + " L" + pt(l.getEndX(), l.getEndY());
            case Polygon p -> pointsPath(p.getPoints(), true);
            case Polyline p -> pointsPath(p.getPoints(), false);
            case Arc a -> arcPath(a);
            case QuadCurve q -> "M" + pt(q.getStartX(), q.getStartY())
                    + " Q" + pt(q.getControlX(), q.getControlY()) + ' ' + pt(q.getEndX(), q.getEndY());
            case CubicCurve c -> "M" + pt(c.getStartX(), c.getStartY())
                    + " C" + pt(c.getControlX1(), c.getControlY1()) + ' ' + pt(c.getControlX2(), c.getControlY2())
                    + ' ' + pt(c.getEndX(), c.getEndY());
            case Path p -> pathElementsData(p.getElements());
            case SVGPath p -> p.getContent();
            default -> {
                warn("Unsupported Shape subclass not exported: " + shape.getClass().getName());
                yield null;
            }
        };
    }

    private static String pt(double x, double y) {
        return fmt(x) + ',' + fmt(y);
    }

    private static String pointsPath(List<Double> pts, boolean close) {
        int n = pts.size() / 2;
        if (n == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder("M").append(pt(pts.get(0), pts.get(1)));
        for (int i = 1; i < n; i++) {
            sb.append(" L").append(pt(pts.get(2 * i), pts.get(2 * i + 1)));
        }
        if (close) {
            sb.append(" Z");
        }
        return sb.toString();
    }

    /**
     * JavaFX Arc: angles in degrees, 0 at 3 o'clock, positive counter-clockwise
     * on screen, i.e. point = (cx + rx*cos(a), cy - ry*sin(a)). Written as SVG
     * elliptical arc commands (split in two so a full 360° arc works).
     */
    private static String arcPath(Arc a) {
        double rx = a.getRadiusX();
        double ry = a.getRadiusY();
        double length = Math.max(-360.0, Math.min(360.0, a.getLength()));
        if (rx <= 0.0 || ry <= 0.0 || length == 0.0) {
            return "";
        }
        double cx = a.getCenterX();
        double cy = a.getCenterY();
        double a0 = Math.toRadians(a.getStartAngle());
        double aMid = Math.toRadians(a.getStartAngle() + length / 2.0);
        double a1 = Math.toRadians(a.getStartAngle() + length);
        String sweep = length > 0.0 ? "0" : "1";    // counter-clockwise on screen is SVG sweep 0
        String arcCmd = " A" + fmt(rx) + ',' + fmt(ry) + " 0 0 " + sweep + ' ';
        String start = pt(cx + rx * Math.cos(a0), cy - ry * Math.sin(a0));
        StringBuilder sb = new StringBuilder();
        if (a.getType() == ArcType.ROUND) {
            sb.append('M').append(pt(cx, cy)).append(" L").append(start);
        } else {
            sb.append('M').append(start);
        }
        sb.append(arcCmd).append(pt(cx + rx * Math.cos(aMid), cy - ry * Math.sin(aMid)));
        sb.append(arcCmd).append(pt(cx + rx * Math.cos(a1), cy - ry * Math.sin(a1)));
        if (a.getType() != ArcType.OPEN) {
            sb.append(" Z");
        }
        return sb.toString();
    }

    /**
     * JavaFX path elements map one-to-one onto SVG path commands, including
     * relative (non-absolute) elements.
     */
    private String pathElementsData(List<PathElement> elements) {
        StringBuilder sb = new StringBuilder();
        for (PathElement pe : elements) {
            boolean abs = pe.isAbsolute();
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            switch (pe) {
                case MoveTo m -> sb.append(abs ? 'M' : 'm').append(pt(m.getX(), m.getY()));
                case LineTo l -> sb.append(abs ? 'L' : 'l').append(pt(l.getX(), l.getY()));
                case HLineTo h -> sb.append(abs ? 'H' : 'h').append(fmt(h.getX()));
                case VLineTo v -> sb.append(abs ? 'V' : 'v').append(fmt(v.getY()));
                case QuadCurveTo q -> sb.append(abs ? 'Q' : 'q')
                        .append(pt(q.getControlX(), q.getControlY())).append(' ').append(pt(q.getX(), q.getY()));
                case CubicCurveTo c -> sb.append(abs ? 'C' : 'c')
                        .append(pt(c.getControlX1(), c.getControlY1())).append(' ')
                        .append(pt(c.getControlX2(), c.getControlY2())).append(' ')
                        .append(pt(c.getX(), c.getY()));
                case ArcTo a -> sb.append(abs ? 'A' : 'a')
                        .append(fmt(a.getRadiusX())).append(',').append(fmt(a.getRadiusY())).append(' ')
                        .append(fmt(a.getXAxisRotation())).append(' ')
                        .append(a.isLargeArcFlag() ? '1' : '0').append(' ')
                        .append(a.isSweepFlag() ? '1' : '0').append(' ')
                        .append(pt(a.getX(), a.getY()));
                case ClosePath ignored -> sb.append('Z');
                default -> warn("Unsupported PathElement ignored: " + pe.getClass().getName());
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Text
    // ------------------------------------------------------------------

    private void exportText(Text text) {
        String content = text.getText();
        if (content == null || content.isEmpty()) {
            return;
        }
        Paint fillPaint = usablePaint(text.getFill());
        Paint strokePaint = text.getStrokeWidth() > 0.0 ? usablePaint(text.getStroke()) : null;
        boolean doFill = fillPaint != null;
        boolean doStroke = strokePaint != null;
        if (!doFill && !doStroke) {
            return;
        }
        if (text.getParent() instanceof TextFlow) {
            warn("Text inside a TextFlow is positioned from its own x/y, not the flow's line layout; may be misplaced");
        }
        if (text.isUnderline() || text.isStrikethrough()) {
            warn("Text underline/strikethrough is not exported");
        }
        String[] lines = content.split("\n", -1);
        double wrappingWidth = text.getWrappingWidth();

        // Measure with an unattached helper so the node's boundsType doesn't matter.
        Text probe = new Text("Xg");
        probe.setFont(text.getFont());
        probe.setTextOrigin(VPos.TOP);
        double lineHeight = probe.getLayoutBounds().getHeight();
        double baselineFromTop = probe.getBaselineOffset();
        double lineStep = lineHeight + text.getLineSpacing();
        double blockHeight = lines.length * lineHeight + (lines.length - 1) * text.getLineSpacing();

        double[] widths = new double[lines.length];
        double maxWidth = 0.0;
        for (int i = 0; i < lines.length; i++) {
            probe.setText(lines[i]);
            widths[i] = probe.getLayoutBounds().getWidth();
            maxWidth = Math.max(maxWidth, widths[i]);
        }
        if (wrappingWidth > 0.0 && maxWidth > wrappingWidth + 0.5) {
            warn("Text automatic wrapping (wrappingWidth) is not reproduced; only explicit newlines break lines");
        }
        double blockWidth = wrappingWidth > 0.0 ? wrappingWidth : maxWidth;

        double top = switch (text.getTextOrigin()) {
            case TOP -> text.getY();
            case CENTER -> text.getY() - blockHeight / 2.0;
            case BOTTOM -> text.getY() - blockHeight;
            default -> text.getY() - baselineFromTop;
        };

        gc.setFont(text.getFont());
        gc.setTextBaseline(VPos.BASELINE);
        if (doFill) {
            gc.setFill(fillPaint);
        }
        if (doStroke) {
            applyStroke(text, strokePaint);
        }
        TextAlignment align = text.getTextAlignment();
        boolean multiLine = lines.length > 1;
        if (multiLine) {
            gc.beginGroup(text.getId(), 1.0);
        }
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].isEmpty()) {
                continue;
            }
            // Use SVG text-anchor for single lines so the alignment stays editable.
            double x = text.getX();
            TextAlignment lineAlign = TextAlignment.LEFT;
            if (align == TextAlignment.CENTER) {
                x += blockWidth / 2.0;
                lineAlign = TextAlignment.CENTER;
            } else if (align == TextAlignment.RIGHT) {
                x += blockWidth;
                lineAlign = TextAlignment.RIGHT;
            } else if (align == TextAlignment.JUSTIFY && multiLine) {
                warn("Justified text is exported left-aligned");
            }
            gc.setTextAlign(lineAlign);
            if (!multiLine) {
                gc.setId(text.getId());
            }
            gc.drawText(lines[i], x, top + baselineFromTop + i * lineStep, doFill, doStroke);
        }
        if (multiLine) {
            gc.endGroup();
        }
    }

    // ------------------------------------------------------------------
    // Region backgrounds and borders (optional)
    // ------------------------------------------------------------------

    private void exportRegion(Region region) {
        double w = region.getWidth();
        double h = region.getHeight();
        if (w <= 0.0 || h <= 0.0) {
            return;
        }
        Background bg = region.getBackground();
        if (bg != null) {
            if (!bg.getImages().isEmpty()) {
                warn("Region background images are not exported");
            }
            for (BackgroundFill bf : bg.getFills()) {
                Paint p = usablePaint(bf.getFill());
                if (p == null) {
                    continue;
                }
                Insets in = bf.getInsets();
                double[] r = cornerRadius(bf.getRadii(), w, h);
                gc.setFill(p);
                gc.drawRect(in.getLeft(), in.getTop(), w - in.getLeft() - in.getRight(),
                        h - in.getTop() - in.getBottom(), 2.0 * r[0], 2.0 * r[1], true, false);
            }
        }
        Border border = region.getBorder();
        if (border != null) {
            if (!border.getImages().isEmpty()) {
                warn("Region border images are not exported");
            }
            for (BorderStroke bs : border.getStrokes()) {
                Paint p = usablePaint(bs.getTopStroke());
                double lw = bs.getWidths().getTop();
                if (p == null || lw <= 0.0) {
                    continue;
                }
                if (!bs.isStrokeUniform()) {
                    warn("Non-uniform region borders are drawn using the top side's color and width");
                }
                Insets in = bs.getInsets();
                double half = lw / 2.0;
                double[] r = cornerRadius(bs.getRadii(), w, h);
                gc.setStroke(p);
                gc.setLineWidth(lw);
                gc.setLineDashes((double[]) null);
                gc.drawRect(in.getLeft() + half, in.getTop() + half, w - in.getLeft() - in.getRight() - lw,
                        h - in.getTop() - in.getBottom() - lw, 2.0 * r[0], 2.0 * r[1], false, true);
            }
        }
    }

    private double[] cornerRadius(CornerRadii radii, double w, double h) {
        if (radii == null || (radii.isUniform() && radii.getTopLeftHorizontalRadius() == 0.0)) {
            return new double[]{0.0, 0.0};
        }
        if (!radii.isUniform()) {
            warn("Non-uniform region corner radii are drawn using the top-left radius");
        }
        double rx = radii.getTopLeftHorizontalRadius();
        double ry = radii.getTopLeftVerticalRadius();
        if (radii.isTopLeftHorizontalRadiusAsPercentage()) {
            rx *= w;
        }
        if (radii.isTopLeftVerticalRadiusAsPercentage()) {
            ry *= h;
        }
        return new double[]{rx, ry};
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /**
     * Returns the paint if it should be drawn, or null for no paint, fully
     * transparent colors, and paints that cannot be exported.
     */
    private Paint usablePaint(Paint paint) {
        if (paint == null) {
            return null;
        }
        if (paint instanceof Color c) {
            return c.getOpacity() > 0.0 ? c : null;
        }
        if (paint instanceof ImagePattern) {
            warn("ImagePattern paints are not exported");
            return null;
        }
        return paint;
    }

    private void warn(String msg) {
        warnings.add(msg);
    }
}
