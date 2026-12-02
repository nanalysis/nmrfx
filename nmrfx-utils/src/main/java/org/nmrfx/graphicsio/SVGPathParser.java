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

import javafx.scene.transform.Affine;

import java.util.Locale;

/**
 * Utilities for SVG path data: building path strings for common shapes and
 * converting path data into moveTo / lineTo / bezierCurveTo / closePath calls
 * on a {@link GraphicsContextInterface}, for formats without native path-data
 * support (e.g. PDF). Quadratic curves and elliptical arcs are converted to
 * cubic Béziers.
 */
public final class SVGPathParser {

    private static final double EPS = 1.0e-9;

    private SVGPathParser() {
    }

    /**
     * Formats a number for SVG output: locale independent, up to 4 decimals,
     * no trailing zeros.
     */
    public static String fmt(double v) {
        if (Math.abs(v) < 5.0e-5) {
            return "0";
        }
        String s = String.format(Locale.ROOT, "%.4f", v);
        int end = s.length();
        while (s.charAt(end - 1) == '0') {
            end--;
        }
        if (s.charAt(end - 1) == '.') {
            end--;
        }
        return s.substring(0, end);
    }

    /**
     * Path data for a rectangle with elliptical corner radii rx, ry (clamped to
     * half the width/height as JavaFX does).
     */
    public static String roundRectPath(double x, double y, double w, double h, double rx, double ry) {
        rx = Math.min(Math.max(rx, 0.0), w / 2.0);
        ry = Math.min(Math.max(ry, 0.0), h / 2.0);
        StringBuilder sb = new StringBuilder();
        if (rx <= 0.0 || ry <= 0.0) {
            sb.append('M').append(fmt(x)).append(',').append(fmt(y))
                    .append(" H").append(fmt(x + w))
                    .append(" V").append(fmt(y + h))
                    .append(" H").append(fmt(x))
                    .append(" Z");
            return sb.toString();
        }
        String a = " A" + fmt(rx) + ',' + fmt(ry) + " 0 0 1 ";
        sb.append('M').append(fmt(x + rx)).append(',').append(fmt(y))
                .append(" H").append(fmt(x + w - rx))
                .append(a).append(fmt(x + w)).append(',').append(fmt(y + ry))
                .append(" V").append(fmt(y + h - ry))
                .append(a).append(fmt(x + w - rx)).append(',').append(fmt(y + h))
                .append(" H").append(fmt(x + rx))
                .append(a).append(fmt(x)).append(',').append(fmt(y + h - ry))
                .append(" V").append(fmt(y + ry))
                .append(a).append(fmt(x + rx)).append(',').append(fmt(y))
                .append(" Z");
        return sb.toString();
    }

    /**
     * Path data for a full ellipse (two half arcs).
     */
    public static String ellipsePath(double cx, double cy, double rx, double ry) {
        String a = " A" + fmt(rx) + ',' + fmt(ry) + " 0 1 1 ";
        return "M" + fmt(cx + rx) + ',' + fmt(cy)
                + a + fmt(cx - rx) + ',' + fmt(cy)
                + a + fmt(cx + rx) + ',' + fmt(cy) + " Z";
    }

    /**
     * Parses SVG path data and emits it to gc as moveTo / lineTo /
     * bezierCurveTo / closePath, mapping every point through xf (may be null).
     *
     * @throws IllegalArgumentException if the path data is malformed; segments
     *                                  before the error have already been emitted
     */
    public static void emit(String pathData, Affine xf, GraphicsContextInterface gc) {
        if (pathData == null || pathData.isBlank()) {
            return;
        }
        new Parser(pathData, new Sink(xf, gc)).parse();
    }

    // ------------------------------------------------------------------

    /**
     * Receives path segments in path coordinates, tracks the current point and
     * forwards transformed segments to the graphics context.
     */
    private static final class Sink {

        private final Affine xf;
        private final GraphicsContextInterface gc;
        double curX;
        double curY;
        private double startX;
        private double startY;
        private boolean open = false;

        Sink(Affine xf, GraphicsContextInterface gc) {
            this.xf = xf;
            this.gc = gc;
        }

        private double tx(double x, double y) {
            return xf == null ? x : xf.getMxx() * x + xf.getMxy() * y + xf.getTx();
        }

        private double ty(double x, double y) {
            return xf == null ? y : xf.getMyx() * x + xf.getMyy() * y + xf.getTy();
        }

        void moveTo(double x, double y) {
            gc.moveTo(tx(x, y), ty(x, y));
            curX = x;
            curY = y;
            startX = x;
            startY = y;
            open = true;
        }

        private void ensureOpen() {
            if (!open) {
                moveTo(curX, curY);
            }
        }

        void lineTo(double x, double y) {
            ensureOpen();
            gc.lineTo(tx(x, y), ty(x, y));
            curX = x;
            curY = y;
        }

        void cubicTo(double x1, double y1, double x2, double y2, double x, double y) {
            ensureOpen();
            gc.bezierCurveTo(tx(x1, y1), ty(x1, y1), tx(x2, y2), ty(x2, y2), tx(x, y), ty(x, y));
            curX = x;
            curY = y;
        }

        void quadTo(double qx, double qy, double x, double y) {
            double x0 = curX;
            double y0 = curY;
            cubicTo(x0 + 2.0 / 3.0 * (qx - x0), y0 + 2.0 / 3.0 * (qy - y0),
                    x + 2.0 / 3.0 * (qx - x), y + 2.0 / 3.0 * (qy - y), x, y);
        }

        void close() {
            if (open) {
                gc.closePath();
            }
            open = false;
            curX = startX;
            curY = startY;
        }

        /**
         * Arc of a (rotated) ellipse as cubic Béziers from parametric angle t0
         * sweeping dt radians (y-down coordinates).
         */
        void ellipticalArc(double cx, double cy, double rx, double ry, double phi, double t0, double dt) {
            int nSegs = Math.max(1, (int) Math.ceil(Math.abs(dt) / (Math.PI / 2.0) - 1.0e-9));
            double step = dt / nSegs;
            double k = 4.0 / 3.0 * Math.tan(step / 4.0);
            double cosPhi = Math.cos(phi);
            double sinPhi = Math.sin(phi);
            double t = t0;
            for (int i = 0; i < nSegs; i++) {
                double t1 = t + step;
                double c0 = Math.cos(t);
                double s0 = Math.sin(t);
                double c1 = Math.cos(t1);
                double s1 = Math.sin(t1);
                double p1x = c0 - k * s0;
                double p1y = s0 + k * c0;
                double p2x = c1 + k * s1;
                double p2y = s1 - k * c1;
                cubicTo(cx + rx * p1x * cosPhi - ry * p1y * sinPhi, cy + rx * p1x * sinPhi + ry * p1y * cosPhi,
                        cx + rx * p2x * cosPhi - ry * p2y * sinPhi, cy + rx * p2x * sinPhi + ry * p2y * cosPhi,
                        cx + rx * c1 * cosPhi - ry * s1 * sinPhi, cy + rx * c1 * sinPhi + ry * s1 * cosPhi);
                t = t1;
            }
        }

        /**
         * SVG endpoint arc (SVG 1.1 implementation notes F.6.5, F.6.6).
         */
        void arcTo(double rx, double ry, double rotDeg, boolean largeArc, boolean sweep, double x, double y) {
            double x1 = curX;
            double y1 = curY;
            if (Math.abs(x1 - x) < EPS && Math.abs(y1 - y) < EPS) {
                return;
            }
            rx = Math.abs(rx);
            ry = Math.abs(ry);
            if (rx < EPS || ry < EPS) {
                lineTo(x, y);
                return;
            }
            double phi = Math.toRadians(rotDeg % 360.0);
            double cosPhi = Math.cos(phi);
            double sinPhi = Math.sin(phi);
            double dx2 = (x1 - x) / 2.0;
            double dy2 = (y1 - y) / 2.0;
            double x1p = cosPhi * dx2 + sinPhi * dy2;
            double y1p = -sinPhi * dx2 + cosPhi * dy2;
            double lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry);
            if (lambda > 1.0) {
                double s = Math.sqrt(lambda);
                rx *= s;
                ry *= s;
            }
            double rx2 = rx * rx;
            double ry2 = ry * ry;
            double num = rx2 * ry2 - rx2 * y1p * y1p - ry2 * x1p * x1p;
            double den = rx2 * y1p * y1p + ry2 * x1p * x1p;
            double coef = den == 0.0 ? 0.0 : Math.sqrt(Math.max(0.0, num / den));
            if (largeArc == sweep) {
                coef = -coef;
            }
            double cxp = coef * (rx * y1p / ry);
            double cyp = coef * -(ry * x1p / rx);
            double cx = cosPhi * cxp - sinPhi * cyp + (x1 + x) / 2.0;
            double cy = sinPhi * cxp + cosPhi * cyp + (y1 + y) / 2.0;
            double ux = (x1p - cxp) / rx;
            double uy = (y1p - cyp) / ry;
            double vx = (-x1p - cxp) / rx;
            double vy = (-y1p - cyp) / ry;
            double theta1 = Math.atan2(uy, ux);
            double dTheta = Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy);
            if (!sweep && dTheta > 0.0) {
                dTheta -= 2.0 * Math.PI;
            } else if (sweep && dTheta < 0.0) {
                dTheta += 2.0 * Math.PI;
            }
            ellipticalArc(cx, cy, rx, ry, phi, theta1, dTheta);
            curX = x;
            curY = y;
        }
    }

    // ------------------------------------------------------------------

    private static final class Parser {

        private final String s;
        private final Sink g;
        private int pos = 0;
        private double lastCubicCX;
        private double lastCubicCY;
        private double lastQuadCX;
        private double lastQuadCY;

        Parser(String s, Sink g) {
            this.s = s;
            this.g = g;
        }

        void parse() {
            char cmd = 0;
            char prev = 0;
            while (true) {
                skipSeparators();
                if (pos >= s.length()) {
                    break;
                }
                char c = s.charAt(pos);
                if (Character.isLetter(c)) {
                    cmd = c;
                    pos++;
                } else if (cmd == 0) {
                    throw new IllegalArgumentException("path data must start with a command at " + pos);
                } else if (cmd == 'M') {
                    cmd = 'L';
                } else if (cmd == 'm') {
                    cmd = 'l';
                }
                boolean rel = Character.isLowerCase(cmd);
                double ox = rel ? g.curX : 0.0;
                double oy = rel ? g.curY : 0.0;
                switch (Character.toUpperCase(cmd)) {
                    case 'M' -> g.moveTo(ox + num(), oy + num());
                    case 'L' -> g.lineTo(ox + num(), oy + num());
                    case 'H' -> g.lineTo(ox + num(), g.curY);
                    case 'V' -> g.lineTo(g.curX, oy + num());
                    case 'C' -> {
                        double x1 = ox + num();
                        double y1 = oy + num();
                        double x2 = ox + num();
                        double y2 = oy + num();
                        double x = ox + num();
                        double y = oy + num();
                        g.cubicTo(x1, y1, x2, y2, x, y);
                        lastCubicCX = x2;
                        lastCubicCY = y2;
                    }
                    case 'S' -> {
                        double x1 = g.curX;
                        double y1 = g.curY;
                        char p = Character.toUpperCase(prev);
                        if (p == 'C' || p == 'S') {
                            x1 = 2.0 * g.curX - lastCubicCX;
                            y1 = 2.0 * g.curY - lastCubicCY;
                        }
                        double x2 = ox + num();
                        double y2 = oy + num();
                        double x = ox + num();
                        double y = oy + num();
                        g.cubicTo(x1, y1, x2, y2, x, y);
                        lastCubicCX = x2;
                        lastCubicCY = y2;
                    }
                    case 'Q' -> {
                        double qx = ox + num();
                        double qy = oy + num();
                        double x = ox + num();
                        double y = oy + num();
                        g.quadTo(qx, qy, x, y);
                        lastQuadCX = qx;
                        lastQuadCY = qy;
                    }
                    case 'T' -> {
                        double qx = g.curX;
                        double qy = g.curY;
                        char p = Character.toUpperCase(prev);
                        if (p == 'Q' || p == 'T') {
                            qx = 2.0 * g.curX - lastQuadCX;
                            qy = 2.0 * g.curY - lastQuadCY;
                        }
                        double x = ox + num();
                        double y = oy + num();
                        g.quadTo(qx, qy, x, y);
                        lastQuadCX = qx;
                        lastQuadCY = qy;
                    }
                    case 'A' -> {
                        double rx = num();
                        double ry = num();
                        double rot = num();
                        boolean large = flag();
                        boolean sweep = flag();
                        double x = ox + num();
                        double y = oy + num();
                        g.arcTo(rx, ry, rot, large, sweep, x, y);
                    }
                    case 'Z' -> g.close();
                    default -> throw new IllegalArgumentException("unknown command '" + cmd + "'");
                }
                prev = cmd;
                if (Character.toUpperCase(cmd) == 'Z') {
                    cmd = 0;
                    skipSeparators();
                    if (pos < s.length() && !Character.isLetter(s.charAt(pos))) {
                        throw new IllegalArgumentException("number after Z at " + pos);
                    }
                }
            }
        }

        private void skipSeparators() {
            while (pos < s.length() && (Character.isWhitespace(s.charAt(pos)) || s.charAt(pos) == ',')) {
                pos++;
            }
        }

        private boolean flag() {
            skipSeparators();
            if (pos >= s.length()) {
                throw new IllegalArgumentException("missing arc flag");
            }
            char c = s.charAt(pos++);
            if (c == '0') {
                return false;
            } else if (c == '1') {
                return true;
            }
            throw new IllegalArgumentException("bad arc flag '" + c + "'");
        }

        private double num() {
            skipSeparators();
            int start = pos;
            if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                pos++;
            }
            boolean seenDot = false;
            boolean seenDigit = false;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (Character.isDigit(c)) {
                    seenDigit = true;
                    pos++;
                } else if (c == '.' && !seenDot) {
                    seenDot = true;
                    pos++;
                } else {
                    break;
                }
            }
            if (seenDigit && pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                int save = pos;
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) {
                    pos++;
                }
                int expStart = pos;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) {
                    pos++;
                }
                if (pos == expStart) {
                    pos = save;
                }
            }
            if (!seenDigit) {
                throw new IllegalArgumentException("expected number at " + start);
            }
            return Double.parseDouble(s.substring(start, pos));
        }
    }
}
