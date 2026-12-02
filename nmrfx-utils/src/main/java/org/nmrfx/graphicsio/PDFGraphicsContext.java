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
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBoolean;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.function.PDFunction;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType3;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType3;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.util.Matrix;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.geom.AffineTransform;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes drawing calls to a single-page PDF.
 * <p>
 * The mapping from canvas coordinates (y down) to the page (scale to fit,
 * border, y flip, optional landscape rotation) is set once as the content
 * stream's transformation matrix. All drawing calls then use canvas
 * coordinates, and translate / rotate / scale / transform / setTransform apply
 * to every element, as on a JavaFX Canvas. Shapes are written with native PDF
 * path operators (rectangles use {@code re}; fill and stroke are one
 * operation), text is real text, and gradients become shading patterns.
 * <p>
 * Line widths and dash lengths are in output points by default, as before.
 * Call {@link #setScaleLineWidths(boolean)} with true to scale them with the
 * drawing (GroupExporter does this).
 *
 * @author brucejohnson
 */
public class PDFGraphicsContext implements GraphicsContextInterface {
    private static final Logger log = LoggerFactory.getLogger(PDFGraphicsContext.class);
    private static final float KAPPA = 0.552284749831f;

    PDPageContentStream contentStream;
    PDDocument doc = null;
    PDPage page;
    String fileName;
    PDFont defaultFont = PDType1Font.HELVETICA;
    float pageWidth;
    float pageHeight;
    float border = 36.0f;
    double canvasWidth;
    double canvasHeight;
    double scaleX;
    double scaleY;
    boolean landScape = false;

    /** Canvas-to-PDF-user-space mapping (landscape rotation, border, scale, y flip). */
    private Affine baseTransform = new Affine();
    private State state = new State();
    private final Deque<State> stateStack = new ArrayDeque<>();
    private final Deque<Double> groupAlphaStack = new ArrayDeque<>();
    private final Map<String, PDExtendedGraphicsState> alphaStates = new HashMap<>();
    private final Map<String, PDFont> fonts = new HashMap<>();

    // current path, in user coordinates, for gradient bounds and empty-path checks
    private boolean pathHasSegments = false;
    private double curX;
    private double curY;
    private double minX;
    private double minY;
    private double maxX;
    private double maxY;

    /**
     * Graphics state that mirrors what PDF q / Q save and restore, plus values
     * this class needs to know (paints and font are applied when drawing).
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
        double groupAlpha = 1.0;
        Font font = Font.font("Helvetica", 12);
        TextAlignment textAlignment = TextAlignment.LEFT;
        VPos textBaseline = VPos.BASELINE;
        Affine transform = new Affine();
        boolean scaleLineWidths = false;
        // alpha currently set in the PDF graphics state (restored by Q)
        double appliedFillAlpha = 1.0;
        double appliedStrokeAlpha = 1.0;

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
            s.groupAlpha = groupAlpha;
            s.font = font;
            s.textAlignment = textAlignment;
            s.textBaseline = textBaseline;
            s.transform = transform.clone();
            s.scaleLineWidths = scaleLineWidths;
            s.appliedFillAlpha = appliedFillAlpha;
            s.appliedStrokeAlpha = appliedStrokeAlpha;
            return s;
        }
    }

    public void create(boolean landScape, double width, double height, Double outputWidth, Double outputHeight, String fileName) throws GraphicsIOException {
        this.landScape = landScape;
        this.fileName = fileName;
        doc = new PDDocument();
        InputStream iStream = PDFGraphicsContext.class.getResourceAsStream("/LiberationSans-Regular.ttf");
        if (iStream == null) {
            log.info("LiberationSans-Regular.ttf not found; using Helvetica");
        } else {
            try {
                defaultFont = PDType0Font.load(doc, iStream);
            } catch (IOException ex) {
                log.warn(ex.getMessage(), ex);
            }
        }

        try {
            PDRectangle pdfRectangle;
            if ((outputWidth == null) || (outputHeight == null)) {
                pdfRectangle = PDRectangle.LETTER;
            } else {
                pdfRectangle = new PDRectangle(outputWidth.floatValue(), outputHeight.floatValue());
            }

            page = new PDPage(pdfRectangle);
            doc.addPage(page);
            PDRectangle pageSize = page.getMediaBox();
            pageWidth = pageSize.getWidth();
            pageHeight = pageSize.getHeight();
            canvasWidth = width;
            canvasHeight = height;
            scaleX = (pageHeight - 2.0f * border) / canvasWidth;
            scaleY = (pageWidth - 2.0f * border) / canvasHeight;
            if (scaleX > scaleY) {
                scaleX = scaleY;
            } else {
                scaleY = scaleX;
            }
            contentStream = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, false);
            if (page.getResources() == null) {
                page.setResources(new PDResources());
            }
            baseTransform = new Affine();
            if (landScape) {
                // rotate and use the lower left corner as the 0,0 reference
                page.setRotation(90);
                Affine land = new Affine(0, -1, pageWidth, 1, 0, 0);
                cm(land);
                baseTransform.append(land);
            }
            // canvas coordinates -> page: x' = s*x + border, y' = pageWidth - border - s*y
            Affine canvasToPage = new Affine(scaleX, 0, border, 0, -scaleY, pageWidth - border);
            cm(canvasToPage);
            baseTransform.append(canvasToPage);
            applyLineWidth();
            applyLineDashes();
        } catch (IOException ioE) {
            throw new GraphicsIOException(ioE.getMessage());
        }
    }

    public void saveFile() throws GraphicsIOException {
        try {
            contentStream.close();
            doc.save(fileName);
            doc.close();
        } catch (IOException ioE) {
            throw new GraphicsIOException(ioE.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Transforms and state
    // ------------------------------------------------------------------

    private static Matrix toMatrix(Affine a) {
        return new Matrix((float) a.getMxx(), (float) a.getMyx(), (float) a.getMxy(), (float) a.getMyy(),
                (float) a.getTx(), (float) a.getTy());
    }

    private void cm(Affine a) throws IOException {
        contentStream.transform(toMatrix(a));
    }

    /**
     * Coordinates are always canvas coordinates now, so this is no longer
     * needed; kept as a no-op for existing callers.
     */
    @Override
    public void nativeCoords(boolean state) {
    }

    @Override
    public void save() {
        try {
            contentStream.saveGraphicsState();
            stateStack.push(state.copy());
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
    }

    @Override
    public void restore() {
        if (stateStack.isEmpty()) {
            log.warn("restore without save");
            return;
        }
        try {
            contentStream.restoreGraphicsState();
            state = stateStack.pop();
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
        pathHasSegments = false;
    }

    @Override
    public Affine getTransform() {
        return state.transform.clone();
    }

    @Override
    public void transform(Affine xform) {
        if (xform.isIdentity()) {
            return;
        }
        try {
            cm(xform);
            state.transform.append(xform);
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
    }

    /**
     * PDF can only concatenate transforms, so this applies
     * inverse(current) x xform.
     */
    @Override
    public void setTransform(Affine xform) {
        Affine target = xform == null ? new Affine() : xform;
        try {
            Affine delta = state.transform.createInverse();
            delta.append(target);
            transform(delta);
            state.transform = target.clone();
        } catch (NonInvertibleTransformException ex) {
            log.warn("Current transform is not invertible; setTransform ignored");
        }
    }

    @Override
    public void translate(double x, double y) {
        transform(new Affine(1, 0, x, 0, 1, y));
    }

    @Override
    public void rotate(double degrees) {
        Affine r = new Affine();
        r.appendRotation(degrees);
        transform(r);
    }

    @Override
    public void scale(double x, double y) {
        transform(new Affine(x, 0, 0, 0, y, 0));
    }

    @Override
    public void beginGroup(String id, double opacity) {
        groupAlphaStack.push(state.groupAlpha);
        state.groupAlpha *= Math.max(0.0, Math.min(1.0, opacity));
    }

    @Override
    public void endGroup() {
        if (!groupAlphaStack.isEmpty()) {
            state.groupAlpha = groupAlphaStack.pop();
        }
    }

    @Override
    public void setEffect(Effect e) {
    }

    // ------------------------------------------------------------------
    // Stroke and fill attributes
    // ------------------------------------------------------------------

    @Override
    public void setScaleLineWidths(boolean scale) {
        state.scaleLineWidths = scale;
        applyLineWidth();
        applyLineDashes();
    }

    /**
     * Factor that converts a width in output points to user units when line
     * widths are not scaled with the drawing.
     */
    private double widthFactor() {
        return state.scaleLineWidths || scaleX == 0.0 ? 1.0 : 1.0 / scaleX;
    }

    private void applyLineWidth() {
        try {
            contentStream.setLineWidth((float) (state.lineWidth * widthFactor()));
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
    }

    private void applyLineDashes() {
        double f = widthFactor();
        float[] floatDashes;
        if (state.lineDashes == null) {
            floatDashes = new float[0];
        } else {
            floatDashes = new float[state.lineDashes.length];
            for (int i = 0; i < floatDashes.length; i++) {
                floatDashes[i] = (float) (state.lineDashes[i] * f);
            }
        }
        try {
            contentStream.setLineDashPattern(floatDashes, (float) (state.lineDashOffset * f));
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
    }

    @Override
    public void setLineWidth(double lw) {
        state.lineWidth = lw;
        applyLineWidth();
    }

    @Override
    public double getLineWidth() {
        return state.lineWidth;
    }

    @Override
    public void setLineDashes(double... dashes) {
        state.lineDashes = dashes == null ? null : dashes.clone();
        applyLineDashes();
    }

    @Override
    public void setLineDashOffset(double offset) {
        state.lineDashOffset = offset;
        applyLineDashes();
    }

    @Override
    public void setLineCap(StrokeLineCap cap) {
        state.lineCap = cap == null ? StrokeLineCap.BUTT : cap;
        int pdCap = switch (state.lineCap) {
            case ROUND -> 1;
            case SQUARE -> 2;
            default -> 0;
        };
        try {
            contentStream.setLineCapStyle(pdCap);
        } catch (IOException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void setLineJoin(StrokeLineJoin join) {
        state.lineJoin = join == null ? StrokeLineJoin.MITER : join;
        int pdJoin = switch (state.lineJoin) {
            case ROUND -> 1;
            case BEVEL -> 2;
            default -> 0;
        };
        try {
            contentStream.setLineJoinStyle(pdJoin);
        } catch (IOException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void setMiterLimit(double limit) {
        state.miterLimit = limit;
        try {
            contentStream.setMiterLimit((float) Math.max(1.0, limit));
        } catch (IOException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void setFillRule(FillRule rule) {
        state.fillRule = rule == null ? FillRule.NON_ZERO : rule;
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
    public void setGlobalAlpha(double alpha) {
        state.globalAlpha = Math.max(0.0, Math.min(1.0, alpha));
    }

    @Override
    public void setFont(Font fxfont) {
        if (fxfont != null) {
            state.font = fxfont;
        }
    }

    @Override
    public Font getFont() {
        return state.font;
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
    // Paint application
    // ------------------------------------------------------------------

    /**
     * Sets the PDF color for fill (nonStroking) or stroke from a Paint and
     * returns the paint's own alpha. Gradients become shading patterns sized to
     * the current path bounds when proportional.
     */
    private double applyPaint(Paint paint, boolean forStroke) throws IOException {
        PDColor color;
        double alpha = 1.0;
        if (paint instanceof Color c) {
            color = new PDColor(new float[]{(float) c.getRed(), (float) c.getGreen(), (float) c.getBlue()},
                    PDDeviceRGB.INSTANCE);
            alpha = c.getOpacity();
        } else if (paint instanceof LinearGradient || paint instanceof RadialGradient) {
            color = gradientColor(paint);
        } else {
            log.warn("Paint type {} not supported in PDF; using black",
                    paint == null ? "null" : paint.getClass().getSimpleName());
            color = new PDColor(new float[]{0f, 0f, 0f}, PDDeviceRGB.INSTANCE);
        }
        if (forStroke) {
            contentStream.setStrokingColor(color);
        } else {
            contentStream.setNonStrokingColor(color);
        }
        return alpha;
    }

    private void applyAlpha(double fillAlpha, double strokeAlpha) throws IOException {
        double base = state.globalAlpha * state.groupAlpha;
        double fa = Math.max(0.0, Math.min(1.0, fillAlpha * base));
        double sa = Math.max(0.0, Math.min(1.0, strokeAlpha * base));
        if (Math.abs(fa - state.appliedFillAlpha) < 1.0e-4 && Math.abs(sa - state.appliedStrokeAlpha) < 1.0e-4) {
            return;
        }
        String key = String.format(Locale.ROOT, "%.4f/%.4f", fa, sa);
        PDExtendedGraphicsState gs = alphaStates.computeIfAbsent(key, k -> {
            PDExtendedGraphicsState g = new PDExtendedGraphicsState();
            g.setNonStrokingAlphaConstant((float) fa);
            g.setStrokingAlphaConstant((float) sa);
            return g;
        });
        contentStream.setGraphicsStateParameters(gs);
        state.appliedFillAlpha = fa;
        state.appliedStrokeAlpha = sa;
    }

    /**
     * Applies colors and alpha for the requested paint operations.
     */
    private void preparePaint(boolean fillMode, boolean strokeMode) throws IOException {
        double fillAlpha = fillMode ? applyPaint(state.fill, false) : 1.0;
        double strokeAlpha = strokeMode ? applyPaint(state.stroke, true) : 1.0;
        applyAlpha(fillAlpha, strokeAlpha);
    }

    private PDColor gradientColor(Paint paint) {
        List<Stop> stops;
        boolean proportional;
        CycleMethod cycle;
        PDShading shading;
        if (paint instanceof LinearGradient lg) {
            stops = lg.getStops();
            proportional = lg.isProportional();
            cycle = lg.getCycleMethod();
            PDShadingType2 axial = new PDShadingType2(new COSDictionary());
            axial.setShadingType(PDShading.SHADING_TYPE2);
            axial.setCoords(floats(lg.getStartX(), lg.getStartY(), lg.getEndX(), lg.getEndY()));
            shading = axial;
        } else {
            RadialGradient rg = (RadialGradient) paint;
            stops = rg.getStops();
            proportional = rg.isProportional();
            cycle = rg.getCycleMethod();
            double a = Math.toRadians(rg.getFocusAngle());
            double d = rg.getFocusDistance() * rg.getRadius();
            double fx = rg.getCenterX() + d * Math.cos(a);
            double fy = rg.getCenterY() + d * Math.sin(a);
            PDShadingType3 radial = new PDShadingType3(new COSDictionary());
            radial.setShadingType(PDShading.SHADING_TYPE3);
            radial.setCoords(floats(fx, fy, 0.0, rg.getCenterX(), rg.getCenterY(), rg.getRadius()));
            shading = radial;
        }
        if (cycle != CycleMethod.NO_CYCLE) {
            log.warn("Gradient cycle method {} not supported in PDF; edge colors are extended", cycle);
        }
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        COSArray extend = new COSArray();
        extend.add(COSBoolean.TRUE);
        extend.add(COSBoolean.TRUE);
        shading.setFunction(stopsFunction(stops));
        ((PDShadingType2) shading).setExtend(extend);   // PDShadingType3 extends PDShadingType2

        // Pattern space is the page's default space, so map through the whole
        // current transform, plus the path bounds for proportional gradients.
        Affine m = baseTransform.clone();
        m.append(state.transform);
        if (proportional) {
            double w = pathHasSegments ? maxX - minX : 0.0;
            double h = pathHasSegments ? maxY - minY : 0.0;
            m.append(new Affine(Math.max(w, 1.0e-6), 0, pathHasSegments ? minX : 0.0,
                    0, Math.max(h, 1.0e-6), pathHasSegments ? minY : 0.0));
        }
        PDShadingPattern pattern = new PDShadingPattern();
        pattern.setShading(shading);
        pattern.setMatrix(new AffineTransform(m.getMxx(), m.getMyx(), m.getMxy(), m.getMyy(), m.getTx(), m.getTy()));
        COSName name = page.getResources().add(pattern);
        return new PDColor(name, new PDPattern(page.getResources()));
    }

    private static COSArray floats(double... values) {
        COSArray array = new COSArray();
        for (double v : values) {
            array.add(new COSFloat((float) v));
        }
        return array;
    }

    private static COSArray rgb(Color c) {
        return floats(c.getRed(), c.getGreen(), c.getBlue());
    }

    private static PDFunction interpolation(Color c0, Color c1) {
        COSDictionary dict = new COSDictionary();
        dict.setInt(COSName.FUNCTION_TYPE, 2);
        dict.setItem(COSName.DOMAIN, floats(0.0, 1.0));
        dict.setItem(COSName.C0, rgb(c0));
        dict.setItem(COSName.C1, rgb(c1));
        dict.setItem(COSName.N, COSInteger.ONE);
        return new PDFunctionType2(dict);
    }

    /**
     * A PDF function from gradient position (0-1) to RGB that reproduces the
     * stops; stop alpha is not supported.
     */
    private static PDFunction stopsFunction(List<Stop> stopList) {
        List<Stop> stops = new ArrayList<>(stopList);
        if (stops.isEmpty()) {
            stops.add(new Stop(0.0, Color.BLACK));
        }
        if (stops.getFirst().getOffset() > 0.0) {
            stops.addFirst(new Stop(0.0, stops.getFirst().getColor()));
        }
        if (stops.getLast().getOffset() < 1.0) {
            stops.add(new Stop(1.0, stops.getLast().getColor()));
        }
        if (stops.size() == 2) {
            return interpolation(stops.get(0).getColor(), stops.get(1).getColor());
        }
        COSDictionary dict = new COSDictionary();
        dict.setInt(COSName.FUNCTION_TYPE, 3);
        dict.setItem(COSName.DOMAIN, floats(0.0, 1.0));
        COSArray functions = new COSArray();
        COSArray bounds = new COSArray();
        COSArray encode = new COSArray();
        for (int i = 0; i < stops.size() - 1; i++) {
            functions.add(interpolation(stops.get(i).getColor(), stops.get(i + 1).getColor()).getCOSObject());
            if (i > 0) {
                bounds.add(new COSFloat((float) stops.get(i).getOffset()));
            }
            encode.add(new COSFloat(0f));
            encode.add(new COSFloat(1f));
        }
        dict.setItem(COSName.FUNCTIONS, functions);
        dict.setItem(COSName.BOUNDS, bounds);
        dict.setItem(COSName.ENCODE, encode);
        return new PDFunctionType3(dict);
    }

    // ------------------------------------------------------------------
    // Paths
    // ------------------------------------------------------------------

    private void include(double x, double y) {
        if (!pathHasSegments) {
            minX = maxX = x;
            minY = maxY = y;
            pathHasSegments = true;
        } else {
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
    }

    /**
     * Adds the extrema of one coordinate of a cubic Bézier to the bounds.
     */
    private static double[] cubicExtrema(double p0, double p1, double p2, double p3) {
        double a = -p0 + 3 * p1 - 3 * p2 + p3;
        double b = 2 * (p0 - 2 * p1 + p2);
        double c = p1 - p0;
        double[] ts = new double[2];
        int n = 0;
        if (Math.abs(a) < 1.0e-12) {
            if (Math.abs(b) > 1.0e-12) {
                ts[n++] = -c / b;
            }
        } else {
            double disc = b * b - 4 * a * c;
            if (disc >= 0) {
                double sq = Math.sqrt(disc);
                ts[n++] = (-b + sq) / (2 * a);
                ts[n++] = (-b - sq) / (2 * a);
            }
        }
        double[] result = new double[n];
        for (int i = 0; i < n; i++) {
            double t = Math.max(0.0, Math.min(1.0, ts[i]));
            double mt = 1 - t;
            result[i] = mt * mt * mt * p0 + 3 * mt * mt * t * p1 + 3 * mt * t * t * p2 + t * t * t * p3;
        }
        return result;
    }

    @Override
    public void beginPath() {
        pathHasSegments = false;
    }

    @Override
    public void moveTo(double x0, double y0) {
        try {
            contentStream.moveTo((float) x0, (float) y0);
            include(x0, y0);
            curX = x0;
            curY = y0;
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
    }

    @Override
    public void lineTo(double x1, double y1) {
        try {
            contentStream.lineTo((float) x1, (float) y1);
            include(x1, y1);
            curX = x1;
            curY = y1;
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
    }

    @Override
    public void bezierCurveTo(double xc1, double yc1, double xc2, double yc2, double x1, double y1) {
        try {
            contentStream.curveTo((float) xc1, (float) yc1, (float) xc2, (float) yc2, (float) x1, (float) y1);
            include(x1, y1);
            for (double x : cubicExtrema(curX, xc1, xc2, x1)) {
                include(x, y1);
            }
            for (double y : cubicExtrema(curY, yc1, yc2, y1)) {
                include(x1, y);
            }
            curX = x1;
            curY = y1;
        } catch (IOException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void closePath() {
        try {
            contentStream.closePath();
        } catch (IOException ex) {
            log.warn(ex.getMessage(), ex);
        }
    }

    @Override
    public void rect(double x, double y, double w, double h) {
        try {
            contentStream.addRect((float) x, (float) y, (float) w, (float) h);
            include(x, y);
            include(x + w, y + h);
            curX = x;
            curY = y;
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
    }

    private void paint(boolean fillMode, boolean strokeMode) {
        if (!pathHasSegments || (!fillMode && !strokeMode)) {
            return;
        }
        boolean evenOdd = state.fillRule == FillRule.EVEN_ODD;
        try {
            preparePaint(fillMode, strokeMode);
            if (fillMode && strokeMode) {
                if (evenOdd) {
                    contentStream.fillAndStrokeEvenOdd();
                } else {
                    contentStream.fillAndStroke();
                }
            } else if (fillMode) {
                if (evenOdd) {
                    contentStream.fillEvenOdd();
                } else {
                    contentStream.fill();
                }
            } else {
                contentStream.stroke();
            }
        } catch (IOException ex) {
            log.error(ex.getMessage(), ex);
        }
        pathHasSegments = false;
    }

    @Override
    public void fill() {
        paint(true, false);
    }

    @Override
    public void stroke() {
        paint(false, true);
    }

    @Override
    public void fillAndStroke() {
        paint(true, true);
    }

    @Override
    public void clip() {
        if (!pathHasSegments) {
            return;
        }
        try {
            if (state.fillRule == FillRule.EVEN_ODD) {
                contentStream.clipEvenOdd();
            } else {
                contentStream.clip();
            }
        } catch (IOException ex) {
            log.warn(ex.getMessage(), ex);
        }
        pathHasSegments = false;
    }

    @Override
    public void clearRect(double x, double y, double w, double h) {
        throw new UnsupportedOperationException("Not supported yet.");
    }

    // ------------------------------------------------------------------
    // Shapes
    // ------------------------------------------------------------------

    @Override
    public void drawRect(double x, double y, double w, double h, double arcWidth, double arcHeight,
                         boolean fillMode, boolean strokeMode) {
        if (w < 0.0 || h < 0.0) {
            return;
        }
        beginPath();
        if (arcWidth > 0.0 && arcHeight > 0.0) {
            appendSVGPath(SVGPathParser.roundRectPath(x, y, w, h, arcWidth / 2.0, arcHeight / 2.0));
        } else {
            rect(x, y, w, h);
        }
        paint(fillMode, strokeMode);
    }

    @Override
    public void fillRect(double x, double y, double w, double h) {
        drawRect(x, y, w, h, 0.0, 0.0, true, false);
    }

    @Override
    public void strokeRect(double x, double y, double w, double h) {
        drawRect(x, y, w, h, 0.0, 0.0, false, true);
    }

    @Override
    public void drawOval(double x, double y, double w, double h, boolean fillMode, boolean strokeMode) {
        double rx = w / 2.0;
        double ry = h / 2.0;
        double cx = x + rx;
        double cy = y + ry;
        beginPath();
        moveTo(cx + rx, cy);
        bezierCurveTo(cx + rx, cy + KAPPA * ry, cx + KAPPA * rx, cy + ry, cx, cy + ry);
        bezierCurveTo(cx - KAPPA * rx, cy + ry, cx - rx, cy + KAPPA * ry, cx - rx, cy);
        bezierCurveTo(cx - rx, cy - KAPPA * ry, cx - KAPPA * rx, cy - ry, cx, cy - ry);
        bezierCurveTo(cx + KAPPA * rx, cy - ry, cx + rx, cy - KAPPA * ry, cx + rx, cy);
        closePath();
        paint(fillMode, strokeMode);
    }

    @Override
    public void fillOval(double x, double y, double w, double h) {
        drawOval(x, y, w, h, true, false);
    }

    @Override
    public void strokeOval(double x, double y, double w, double h) {
        drawOval(x, y, w, h, false, true);
    }

    @Override
    public void drawPolygon(double[] xPoints, double[] yPoints, int nPoints, boolean closed,
                            boolean fillMode, boolean strokeMode) {
        if (nPoints <= 0) {
            return;
        }
        beginPath();
        moveTo(xPoints[0], yPoints[0]);
        for (int i = 1; i < nPoints; i++) {
            lineTo(xPoints[i], yPoints[i]);
        }
        if (closed) {
            closePath();
        }
        paint(fillMode, strokeMode);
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
    public void strokePolyline(double[] x, double[] y, int n) {
        drawPolygon(x, y, n, false, false, true);
    }

    @Override
    public void strokeLine(double x1, double y1, double x2, double y2) {
        beginPath();
        moveTo(x1, y1);
        lineTo(x2, y2);
        paint(false, true);
    }

    // ------------------------------------------------------------------
    // Text
    // ------------------------------------------------------------------

    /**
     * Picks a PDF font for a JavaFX font: the standard 14 fonts for serif,
     * monospaced, bold and italic faces, otherwise the embedded Liberation Sans
     * (which covers Unicode) as before.
     */
    private PDFont pdFont(Font f) {
        String family = f.getFamily() == null ? "" : f.getFamily().toLowerCase(Locale.ROOT);
        String style = (f.getStyle() == null ? "" : f.getStyle().toLowerCase(Locale.ROOT))
                + " " + (f.getName() == null ? "" : f.getName().toLowerCase(Locale.ROOT));
        boolean bold = style.contains("bold") || style.contains("black") || style.contains("heavy");
        boolean italic = style.contains("italic") || style.contains("oblique");
        String key = family + "|" + bold + "|" + italic;
        return fonts.computeIfAbsent(key, k -> {
            if (family.contains("courier") || family.contains("mono")) {
                return bold ? (italic ? PDType1Font.COURIER_BOLD_OBLIQUE : PDType1Font.COURIER_BOLD)
                        : (italic ? PDType1Font.COURIER_OBLIQUE : PDType1Font.COURIER);
            } else if (family.contains("times") || (family.contains("serif") && !family.contains("sans"))) {
                return bold ? (italic ? PDType1Font.TIMES_BOLD_ITALIC : PDType1Font.TIMES_BOLD)
                        : (italic ? PDType1Font.TIMES_ITALIC : PDType1Font.TIMES_ROMAN);
            } else if (bold || italic) {
                return bold ? (italic ? PDType1Font.HELVETICA_BOLD_OBLIQUE : PDType1Font.HELVETICA_BOLD)
                        : PDType1Font.HELVETICA_OBLIQUE;
            }
            return defaultFont;
        });
    }

    private static float stringWidth(PDFont font, String text, float size) throws IOException {
        return font.getStringWidth(text) / 1000.0f * size;
    }

    private float getTextDY(float fontSize) {
        double dYf = switch (state.textBaseline) {
            case BASELINE, BOTTOM -> 0.0;
            case TOP -> 1.0;
            case CENTER -> 0.5;
        };
        return (float) (dYf * fontSize);
    }

    @Override
    public void drawText(String text, double x, double y, boolean fillMode, boolean strokeMode) {
        if (text == null || text.isEmpty() || (!fillMode && !strokeMode)) {
            return;
        }
        float size = (float) state.font.getSize();
        PDFont font = pdFont(state.font);
        float width;
        try {
            width = stringWidth(font, text, size);
        } catch (IOException | IllegalArgumentException ex) {
            // characters not available in a standard 14 font
            font = defaultFont;
            try {
                width = stringWidth(font, text, size);
            } catch (IOException | IllegalArgumentException ex2) {
                log.warn("Text could not be encoded: {}", ex2.getMessage());
                return;
            }
        }
        float dx = switch (state.textAlignment) {
            case CENTER -> width * 0.5f;
            case RIGHT -> width;
            default -> 0.0f;
        };
        float dy = getTextDY(size);
        try {
            preparePaint(fillMode, strokeMode);
            contentStream.beginText();
            contentStream.setFont(font, size);
            if (fillMode && strokeMode) {
                contentStream.setRenderingMode(RenderingMode.FILL_STROKE);
            } else if (strokeMode) {
                contentStream.setRenderingMode(RenderingMode.STROKE);
            }
            // flip y so glyphs are upright in the y-down canvas space
            contentStream.setTextMatrix(new Matrix(1, 0, 0, -1, (float) x - dx, (float) y + dy));
            contentStream.showText(text);
            if (strokeMode) {
                contentStream.setRenderingMode(RenderingMode.FILL);
            }
            contentStream.endText();
        } catch (IOException | IllegalArgumentException ex) {
            log.error(ex.getMessage(), ex);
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
