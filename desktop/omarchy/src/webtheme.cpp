#include "webtheme.h"

#include <QJsonDocument>
#include <QJsonValue>

#include "theme.h"

namespace {

// A step from the background toward the text: surfaces, lines and muted text
// are mixed this way so they read on every theme, light or dark, whatever
// extra keys the theme happens to define.
QColor mix(const QColor &from, const QColor &to, double amount) {
    return QColor::fromRgbF(float(from.redF() + (to.redF() - from.redF()) * amount),
                            float(from.greenF() + (to.greenF() - from.greenF()) * amount),
                            float(from.blueF() + (to.blueF() - from.blueF()) * amount));
}

QString hex(const QColor &color) { return color.name(QColor::HexRgb); }

QString rgba(const QColor &color, double alpha) {
    return QString("rgba(%1, %2, %3, %4)").arg(color.red()).arg(color.green()).arg(color.blue()).arg(alpha);
}

QColor pick(const QVariantMap &colors, const QString &key, const QColor &fallback) {
    const QColor color = colors.value(key).value<QColor>();
    return color.isValid() ? color : fallback;
}

}  // namespace

WebTheme::WebTheme(Theme *theme, QObject *parent) : QObject(parent), m_theme(theme) {
    connect(m_theme, &Theme::changed, this, &WebTheme::rebuild);
    rebuild();
}

void WebTheme::rebuild() {
    const QString next = scriptFor(css(m_theme->colors(), m_theme->accentForeground(), m_theme->light(), m_theme->radius()),
                                   m_theme->light());
    if (next == m_script)
        return;
    m_script = next;
    emit changed();
}

QString WebTheme::css(const QVariantMap &colors, const QColor &accentForeground, bool light, int radius) {
    const QColor bg = pick(colors, "background", light ? QColor("#ffffff") : QColor("#0e0e10"));
    const QColor fg = pick(colors, "foreground", light ? QColor("#1a1a1a") : QColor("#e6e6e9"));
    const QColor accent = pick(colors, "accent", QColor("#FFD60A"));
    const int small = qMin(4, radius);

    const QList<QPair<QString, QString>> vars{
        {"--bg", hex(bg)},
        {"--bg-2", hex(mix(bg, fg, .04))},
        {"--surface", hex(mix(bg, fg, .07))},
        {"--surface-2", hex(mix(bg, fg, .11))},
        {"--surface-3", hex(mix(bg, fg, .16))},
        {"--line", hex(mix(bg, fg, .15))},
        {"--text", hex(fg)},
        {"--muted", hex(mix(bg, fg, .62))},
        {"--accent", hex(accent)},
        {"--accent-ink", hex(accentForeground)},
        {"--accent-soft", rgba(accent, .14)},
        {"--accent-2", hex(pick(colors, "magenta", pick(colors, "blue", accent)))},
        {"--accent-3", hex(accent)},
        {"--pro", hex(pick(colors, "blue", accent))},
        {"--warn", hex(pick(colors, "yellow", accent))},
        {"--danger", hex(pick(colors, "red", accent))},
        {"--ok", hex(pick(colors, "green", accent))},
        {"--glass", hex(mix(bg, fg, .07))},
        {"--glass-bar", hex(mix(bg, fg, .04))},
        {"--glass-line", hex(mix(bg, fg, .15))},
        {"--glass-hi", "transparent"},
        {"--glass-shadow", "none"},
        // Corners match the windows: Hyprland's rounding, sharp by default.
        {"--radius", QString("%1px").arg(radius)},
        {"--radius-sm", QString("%1px").arg(small)},
        {"--shadow", light ? "0 6px 24px rgba(0, 0, 0, .10)" : "0 10px 40px rgba(0, 0, 0, .35)"},
        {"color-scheme", light ? "light" : "dark"},
    };

    // Specific enough, and !important, to win over the page's own palettes
    // (light, dark, Fluent and the colors synced from the phone).
    QString out = ":root, :root[data-theme], :root[data-style], :root[data-fluent] {\n";
    for (const auto &[name, value] : vars)
        out += QString("  %1: %2 !important;\n").arg(name, value);
    out += "}\n";
    out += QString("html, body { background: %1 !important; }\n").arg(hex(bg));
    out += "::selection { background: " + rgba(pick(colors, "selection", accent), light ? .5 : .8) + "; }\n";
    return out;
}

QString WebTheme::scriptFor(const QString &css, bool light) {
    // JSON-quote the stylesheet so nothing in it can end the string early.
    const QString quoted = QString::fromUtf8(QJsonDocument::fromVariant(QVariantList{css}).toJson(QJsonDocument::Compact));
    return QString("(function () {"
                   " var d = document;"
                   " var s = d.getElementById('omarchy-theme');"
                   " if (!s) { s = d.createElement('style'); s.id = 'omarchy-theme'; (d.head || d.documentElement).appendChild(s); }"
                   " s.textContent = %1[0];"
                   " d.documentElement.setAttribute('data-theme', '%2');"
                   " d.documentElement.setAttribute('data-omarchy', '1');"
                   "})();")
        .arg(quoted, light ? "light" : "dark");
}
