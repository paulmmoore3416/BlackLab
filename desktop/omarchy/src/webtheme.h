#pragma once

#include <QColor>
#include <QObject>
#include <QVariantMap>

class Theme;

// The BlackLab web UI draws itself from CSS variables (--bg, --surface,
// --accent…). This turns the Omarchy palette into those variables, and into a
// script that puts them in the page, so the dashboard follows the desktop's
// theme the way the native window does.
class WebTheme : public QObject {
    Q_OBJECT
    Q_PROPERTY(QString script READ script NOTIFY changed)

public:
    explicit WebTheme(Theme *theme, QObject *parent = nullptr);

    QString script() const { return m_script; }

    static QString css(const QVariantMap &colors, const QColor &accentForeground, bool light, int radius);
    static QString scriptFor(const QString &css, bool light);

signals:
    void changed();

private:
    void rebuild();

    Theme *m_theme;
    QString m_script;
};
