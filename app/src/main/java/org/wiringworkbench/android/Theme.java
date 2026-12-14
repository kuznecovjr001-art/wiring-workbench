package org.wiringworkbench.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Typeface;

/**
 * Design tokens of the graphite product style in a dark and a light palette. Every screen and dialog
 * reads colors from here, so a contrast fix is made once. Text pairs are checked for WCAG AA in tests.
 * Values are switched by {@link #apply} before a screen is built; they are not constants on purpose.
 */
final class Theme {
    private Theme() {}

    static final String MODE_SYSTEM = "system", MODE_LIGHT = "light", MODE_DARK = "dark";
    static final String PREFS = "settings";

    static boolean dark = true;
    static int BG, BG_TOP, BAR_TOP, BAR, SURFACE, ELEVATED, LINE, TRACK, INK, SUB, HINT, STEEL, ON_STEEL;
    static int OK, OK_BG, OK_LINE, WARN, WARN_BG, BAD, BAD_BG, BAD_LINE, INFO_BG, CHROME;
    /**
     * Signal red of the train livery: solid fills only — the one main button of a screen, the active tab marker and the
     * header stripe. Never text, never an outline. An error is BAD: a soft coral outline with ✕/⚠ and a word, never a fill.
     */
    static int ACCENT, ACCENT_INK;
    /** Glass over the 3D model and in sheets: translucent graphite / white with a thin light edge (no blur behind a view on Android). */
    static int GLASS, GLASS_EDGE;
    /** Graphite window band of the train: the header in both themes, with its own ink and its own «on» green. */
    static int HEAD, HEAD_INK, HEAD_SUB, HEAD_TILE, HEAD_OK;
    /** IBM Plex (OFL, res/font): text, emphasis, headings, narrow tab labels, codes and counters. */
    static Typeface sans = Typeface.DEFAULT, medium = Typeface.DEFAULT, semibold = Typeface.DEFAULT_BOLD, bold = Typeface.DEFAULT_BOLD,
            condensed = Typeface.DEFAULT_BOLD, mono = Typeface.MONOSPACE, monoBold = Typeface.MONOSPACE;

    static { palette(true); }

    /** Graphite dark (default look) or quiet light graphite for bright workshops. */
    static void palette(boolean darkMode) {
        dark = darkMode;
        if (darkMode) {
            BG = 0xFF101215; BG_TOP = 0xFF1A1E23; BAR_TOP = 0xFF242930; BAR = 0xFF15181D;
            SURFACE = 0xFF1C2025; ELEVATED = 0xFF272D34; LINE = 0xFF373E46; TRACK = 0xFF2C3239;
            INK = 0xFFF0F2F3; SUB = 0xFFA8B0B9; HINT = 0xFF7D8690; STEEL = 0xFFC8D0D8; ON_STEEL = 0xFF101215;
            OK = 0xFF8CC9A6; OK_BG = 0xFF1E2E26; OK_LINE = 0xFF3F6B55;
            WARN = 0xFFD8C39A; WARN_BG = 0xFF2E2A21;
            BAD = 0xFFE7A29B; BAD_BG = 0xFF35221F; BAD_LINE = 0xFF6B3A35;
            INFO_BG = 0xFF233039; CHROME = 0x1FFFFFFF;
            ACCENT = 0xFFD52B32; ACCENT_INK = 0xFFFFFFFF; GLASS = 0xDB1C2025; GLASS_EDGE = 0x29FFFFFF;
            HEAD = 0xFF20252B; HEAD_INK = 0xFFF0F2F3; HEAD_SUB = 0xFFA8B0B9; HEAD_TILE = 0xFF2C3239; HEAD_OK = 0xFF8CC9A6;
        } else {
            BG = 0xFFE9ECEF; BG_TOP = 0xFFF6F7F8; BAR_TOP = 0xFFFFFFFF; BAR = 0xFFF1F3F5;
            SURFACE = 0xFFFFFFFF; ELEVATED = 0xFFF0F2F4; LINE = 0xFFC3C9D0; TRACK = 0xFFDCE0E4;
            INK = 0xFF15181D; SUB = 0xFF4B545E; HINT = 0xFF6B747E; STEEL = 0xFF2B323A; ON_STEEL = 0xFFFFFFFF;
            OK = 0xFF1D6644; OK_BG = 0xFFE2F1E8; OK_LINE = 0xFF8EC3A6;
            WARN = 0xFF6E5210; WARN_BG = 0xFFF8EDD5;
            BAD = 0xFF9E2F26; BAD_BG = 0xFFFAE3E0; BAD_LINE = 0xFFE0A49D;
            INFO_BG = 0xFFE1EAF2; CHROME = 0x14000000;
            // deeper red on the light body so white button text keeps 4.5:1 (WCAG AA)
            ACCENT = 0xFFC41E2A; ACCENT_INK = 0xFFFFFFFF; GLASS = 0xDBFFFFFF; GLASS_EDGE = 0x1F000000;
            HEAD = 0xFF22272D; HEAD_INK = 0xFFFFFFFF; HEAD_SUB = 0xFFB8C0C8; HEAD_TILE = 0xFF30363D; HEAD_OK = 0xFF8CC9A6;
        }
    }

    static SharedPreferences prefs(Context context) { return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static String mode(Context context) { return prefs(context).getString("theme", MODE_SYSTEM); }

    /** Resolves the saved mode against the system night flag and loads the palette. */
    static boolean apply(Context context) {
        String mode = mode(context);
        boolean systemDark = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        palette(MODE_DARK.equals(mode) || MODE_SYSTEM.equals(mode) && systemDark);
        return dark;
    }

    /** Loads the bundled Plex faces once; a missing font keeps the system face instead of failing the screen. */
    static void fonts(Context context) {
        if (sans != Typeface.DEFAULT) return;
        try {
            android.content.res.Resources r = context.getResources();
            sans = r.getFont(R.font.plex_sans_regular); medium = r.getFont(R.font.plex_sans_medium);
            semibold = r.getFont(R.font.plex_sans_semibold); bold = r.getFont(R.font.plex_sans_bold);
            condensed = r.getFont(R.font.plex_condensed_semibold); mono = r.getFont(R.font.plex_mono_medium); monoBold = r.getFont(R.font.plex_mono_semibold);
        } catch (RuntimeException ignored) { }
    }

    /** Relative luminance contrast ratio (WCAG 2.x). */
    static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    private static double luminance(int color) {
        double[] c = {(color >> 16) & 0xFF, (color >> 8) & 0xFF, color & 0xFF};
        for (int i = 0; i < 3; i++) {
            double v = c[i] / 255.0;
            c[i] = v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }
}
