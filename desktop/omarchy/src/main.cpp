// blacklab — BlackLab Desktop for Omarchy: the companion that links your
// BlackLab phone to this computer's AI, in a native window that follows the
// Omarchy theme and language.

#include <QDir>
#include <cstdio>
#include <QGuiApplication>
#include <QStandardPaths>
#include <QtWebEngineQuick/QtWebEngineQuick>
#include <QIcon>
#include <QKeySequence>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QTimer>
#include <QUrl>

#include "companion.h"
#include "theme.h"
#include "translator.h"
#include "webtheme.h"

int main(int argc, char *argv[]) {
    // Commands that need no window: decide before QGuiApplication exists, which
    // aborts without a display.
    const QStringList args = [&] { QStringList a; for (int i = 1; i < argc; ++i) a << QString::fromLocal8Bit(argv[i]); return a; }();
    const bool printTheme = args.contains("--print-web-theme");
    if (printTheme || args.contains("--help") || args.contains("--version"))
        qputenv("QT_QPA_PLATFORM", "offscreen");

    // Must come before the application exists: it shares the GL context the
    // web view draws with.
    QtWebEngineQuick::initialize();
    QGuiApplication app(argc, argv);
    app.setApplicationName("blacklab");
    app.setApplicationVersion("1.0.0");

    // Matches the window to blacklab.desktop, so the compositor (Wayland app_id)
    // and the launcher pick up the installed icon. The compiled-in copy covers
    // a run from build/, and needs qt6-svg's icon engine.
    app.setDesktopFileName("blacklab");
    app.setWindowIcon(QIcon::fromTheme("blacklab", QIcon(":/blacklab.svg")));

    QQuickStyle::setStyle("Material");

    // Installed before anything is translated, and every qsTr() binding is
    // re-evaluated when the Omarchy language changes.
    Translator translator;
    app.installTranslator(&translator);

    if (args.contains("--version")) {
        printf("blacklab %s\n", qPrintable(app.applicationVersion()));
        return 0;
    }
    if (args.contains("--help")) {
        printf("Usage: blacklab              open BlackLab\n"
               "       blacklab --print-web-theme   print the CSS that lays the Omarchy theme over the BlackLab page\n"
               "       blacklab --version\n\n"
               "BLACKLAB_ROOT picks the BlackLab checkout whose companion it runs; BLACKLAB_DESKTOP_PORT its port.\n");
        return 0;
    }

    Theme theme;
    WebTheme webTheme(&theme);
    if (printTheme) {
        printf("%s", qPrintable(WebTheme::css(theme.colors(), theme.accentForeground(), theme.light(), theme.radius())));
        return 0;
    }

    // The companion is the repository's desktop/companion; BLACKLAB_ROOT points
    // at another checkout, and the build bakes in the one it was built from.
    const QString root = qEnvironmentVariableIsSet("BLACKLAB_ROOT") ? qEnvironmentVariable("BLACKLAB_ROOT")
                                                                    : QStringLiteral(BLACKLAB_ROOT_DEFAULT);
    Companion::Config config;
    config.base = QUrl(QString("http://127.0.0.1:%1/").arg(qEnvironmentVariableIsSet("BLACKLAB_DESKTOP_PORT")
                                                                ? qEnvironmentVariable("BLACKLAB_DESKTOP_PORT")
                                                                : QStringLiteral("8770")));
    config.script = QDir(root).filePath("desktop/companion/blacklab_desktop.py");
    const QString cache = QDir::home().filePath(".cache/blacklab-desktop");
    QDir().mkpath(cache);
    config.log = QDir(cache).filePath("companion.log");
    Companion companion(config);

    QQmlApplicationEngine engine;
    QObject::connect(&translator, &Translator::changed, &engine, &QQmlEngine::retranslate);
    engine.rootContext()->setContextProperty("translator", &translator);
    engine.rootContext()->setContextProperty("theme", &theme);
    engine.rootContext()->setContextProperty("companion", &companion);
    engine.rootContext()->setContextProperty("webTheme", &webTheme);
    engine.load(QUrl("qrc:/Main.qml"));
    if (engine.rootObjects().isEmpty())
        return 1;
    companion.refresh();

    // `omarchy agent look app` runs the app offscreen with these set, to see
    // the window without a display: size it to OMARCHY_LOOK_SIZE when given,
    // press the keys in OMARCHY_LOOK_KEYS through the window's Shortcuts,
    // save it once it has settled, and quit.
    if (const QString shot = qEnvironmentVariable("OMARCHY_LOOK_SCREENSHOT"); !shot.isEmpty()) {
        const QStringList size = qEnvironmentVariable("OMARCHY_LOOK_SIZE").split('x');
        if (auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().constFirst()); window && size.size() == 2)
            window->resize(size[0].toInt(), size[1].toInt());
        const QStringList keys = qEnvironmentVariable("OMARCHY_LOOK_KEYS").split(' ', Qt::SkipEmptyParts);
        for (int i = 0; i < keys.size(); ++i) {
            QTimer::singleShot(800 + i * 300, &app, [&engine, key = QKeySequence(keys[i])] {
                for (QObject *shortcut : engine.rootObjects().constFirst()->findChildren<QObject *>()) {
                    if (qstrcmp(shortcut->metaObject()->className(), "QQuickShortcut") == 0
                        && shortcut->property("enabled").toBool()
                        && QKeySequence(shortcut->property("sequence").toString()) == key) {
                        QMetaObject::invokeMethod(shortcut, "activated");
                        break;
                    }
                }
            });
        }
        const int delay = qEnvironmentVariableIsSet("OMARCHY_LOOK_DELAY_MS") ? qEnvironmentVariableIntValue("OMARCHY_LOOK_DELAY_MS") : 1500;
        QTimer::singleShot(800 + keys.size() * 300 + delay, &app, [&engine, shot] {
            if (auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().constFirst()))
                window->grabWindow().save(shot);
            QCoreApplication::quit();
        });
    }

    return app.exec();
}
