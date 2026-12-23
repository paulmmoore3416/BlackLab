#include <QDir>
#include <QFile>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLocalServer>
#include <QLocalSocket>
#include <QQmlApplicationEngine>
#include <QQmlContext>
#include <QQuickItem>
#include <QQuickStyle>
#include <QQuickWindow>
#include <QRegularExpression>
#include <QTemporaryDir>
#include <QtTest>

#include <QJsonArray>
#include <QTcpServer>
#include <QTcpSocket>

#include "companion.h"
#include "theme.h"
#include "translator.h"
#include "webtheme.h"

namespace {

bool write(const QString &path, const QByteArray &contents) {
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(contents) == contents.size();
}

int lines(const QString &path) {
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll().count('\n') : 0;
}

// The window's item with this objectName. What a Repeater, ListView or Loader
// makes isn't a QObject child of the window, so findChild never finds it; walk
// the items instead. Popups aren't items: find those with findChild.
QQuickItem *item(QQuickItem *from, const QString &name) {
    for (auto *child : from->childItems()) {
        if (child->objectName() == name)
            return child;
        if (auto *found = item(child, name))
            return found;
    }
    return nullptr;
}

// A hyprctl that answers with response.json beside it and counts its calls.
QString fakeHyprctl(const QString &directory) {
    const QString command = directory + "/hyprctl";
    write(command, "#!/bin/bash\necho >> '" + directory.toUtf8() + "/calls'\ncat '" + directory.toUtf8()
                       + "/response.json'\n");
    QFile::setPermissions(command, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);
    return command;
}

// A companion that answers /local/status with `status`, and /local/adb/forward
// with `link`, the way blacklab_desktop.py does. Counts what it was asked.
class FakeCompanion : public QTcpServer {
public:
    QJsonObject status{{"companion", true}, {"version", "9.9.9"}};
    QJsonObject link{{"ok", true}, {"message", "USB link ready"}};
    QStringList asked;
    bool headerSeen = true;

    FakeCompanion() {
        connect(this, &QTcpServer::newConnection, this, [this] {
            while (QTcpSocket *socket = nextPendingConnection()) {
                connect(socket, &QTcpSocket::readyRead, socket, [this, socket] {
                    const QByteArray request = socket->readAll();
                    // A POST's body can arrive in a second read; only the head is a request.
                    if (!request.startsWith("GET ") && !request.startsWith("POST "))
                        return;
                    const QList<QByteArray> words = request.split(' ');
                    const QString path = words.size() > 1 ? QString::fromUtf8(words[1]) : QString();
                    asked << path;
                    headerSeen = headerSeen && request.toLower().contains("x-blacklab: 1");
                    const QByteArray body = QJsonDocument(path == "/local/adb/forward" ? link : status).toJson();
                    socket->write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: "
                                  + QByteArray::number(body.size()) + "\r\nConnection: close\r\n\r\n" + body);
                    socket->disconnectFromHost();
                });
            }
        });
    }
    QUrl url() const { return QUrl(QString("http://127.0.0.1:%1/").arg(serverPort())); }
};

// A port nothing listens on: bound, then let go.
QUrl deadUrl() {
    QTcpServer server;
    server.listen(QHostAddress::LocalHost);
    return QUrl(QString("http://127.0.0.1:%1/").arg(server.serverPort()));
}

QJsonObject readCatalog(const QString &path) {
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? QJsonDocument::fromJson(file.readAll()).object() : QJsonObject();
}

// The placeholders in a text, sorted: %1 to %99, and the count (%n, %Ln).
QStringList placeholders(const QString &text) {
    static const QRegularExpression placeholder("%L?(?:[1-9][0-9]?|n)");
    QStringList found;
    for (auto it = placeholder.globalMatch(text); it.hasNext();)
        found << it.next().captured();
    found.sort();
    return found;
}

// Every text the sources hand to qsTr() or tr(), and whether a call passes it
// a count. It walks the code a token at a time, so a string never hides a
// comment or the other way round, C++'s adjacent literals join, and QML's
// single quotes count. A text that isn't a literal can't be in a catalog.
QMap<QString, bool> translatables(const QString &folder, QStringList *problems) {
    QMap<QString, bool> found;
    for (const QFileInfo &info : QDir(folder).entryInfoList({"*.qml", "*.js", "*.cpp", "*.h"}, QDir::Files)) {
        QFile file(info.filePath());
        if (!file.open(QIODevice::ReadOnly))
            continue;
        const QString code = QString::fromUtf8(file.readAll());
        qsizetype i = 0;
        auto literal = [&](QString *text) {
            const QChar quote = code[i++];
            for (; i < code.size() && code[i] != quote; ++i) {
                if (code[i] == '\\' && i + 1 < code.size()) {
                    const QChar escaped = code[++i];
                    const int digits = escaped == 'u' ? 4 : escaped == 'x' ? 2 : 0;
                    bool hex = false;
                    const ushort unit = code.mid(i + 1, digits).toUShort(&hex, 16);
                    if (digits && hex) {
                        *text += QChar(unit);
                        i += digits;
                    } else {
                        *text += escaped == 'n' ? QChar('\n') : escaped == 't' ? QChar('\t') : escaped;
                    }
                } else {
                    *text += code[i];
                }
            }
            ++i;
        };
        auto skipSpace = [&] {
            while (i < code.size() && code[i].isSpace())
                ++i;
        };
        while (i < code.size()) {
            const QChar c = code[i];
            if (code.mid(i, 2) == "//") {
                i = code.indexOf('\n', i);
                if (i < 0)
                    break;
            } else if (code.mid(i, 2) == "/*") {
                i = code.indexOf("*/", i + 2);
                if (i < 0)
                    break;
                i += 2;
            } else if (c == '"' || c == '\'') {
                QString skipped;
                literal(&skipped);
            } else if (c.isLetter() || c == '_') {
                const qsizetype start = i;
                while (i < code.size() && (code[i].isLetterOrNumber() || code[i] == '_'))
                    ++i;
                const QString word = code.mid(start, i - start);
                skipSpace();
                if ((word != "qsTr" && word != "tr") || i >= code.size() || code[i] != '(')
                    continue;
                ++i;
                skipSpace();
                if (i >= code.size() || (code[i] != '"' && code[i] != '\'')) {
                    *problems << info.fileName() + ": not a literal: " + code.mid(start, 40);
                    continue;
                }
                QString text;
                do {
                    literal(&text);
                    skipSpace();
                } while (i < code.size() && code[i] == '"');
                // The arguments after the text, to the call's closing parenthesis.
                int depth = 0, commas = 0;
                while (i < code.size()) {
                    const QChar d = code[i];
                    if (d == '"' || d == '\'') {
                        QString skipped;
                        literal(&skipped);
                        continue;
                    }
                    if (d == '(' || d == '[' || d == '{')
                        ++depth;
                    else if ((d == ')' || d == ']' || d == '}') && depth-- == 0)
                        break;
                    else if (d == ',' && depth == 0)
                        ++commas;
                    ++i;
                }
                found[text] = found.value(text) || commas >= 2;
            } else {
                ++i;
            }
        }
    }
    return found;
}

} // namespace

class BlackLabTests : public QObject {
    Q_OBJECT

private slots:
    void initTestCase() { QQuickStyle::setStyle("Material"); }

    void statusReadsALinkedPhone() {
        const auto s = Companion::parseStatus(QJsonDocument::fromJson("{\n" "            \"companion\": true, \"version\": \"1.17.0\", \"model\": \"qwen3:8b\", \"claude\": true,\n" "            \"ollama\": [\"qwen3:8b\", \"granite4:tiny-h\"],\n" "            \"adb\": {\"available\": true, \"devices\": [\n" "                {\"serial\": \"emulator-5554\", \"state\": \"device\", \"model\": \"sdk\", \"emulator\": true},\n" "                {\"serial\": \"57021\", \"state\": \"device\", \"model\": \"Pixel 10 Pro XL\", \"emulator\": false}]},\n" "            \"phone_ai\": {\"paired_recently\": true, \"phone\": \"\"}}").object());
        QCOMPARE(s.version, QString("1.17.0"));
        QCOMPARE(s.phoneState, QString("linked"));
        QCOMPARE(s.phone, QString("Pixel 10 Pro XL"));
        QCOMPARE(s.model, QString("qwen3:8b"));
        QCOMPARE(s.localModels, 2);
        QVERIFY(s.claude);
    }

    void statusTellsThePhoneStates() {
        auto state = [](const char *json) { return Companion::parseStatus(QJsonDocument::fromJson(json).object()).phoneState; };
        QCOMPARE(state("{\"adb\": {\"available\": true, \"devices\": [{\"serial\": \"a\", \"state\": \"device\", \"model\": \"Pixel\"}]}}"),
                 QString("connected"));
        QCOMPARE(state("{\"adb\": {\"available\": true, \"devices\": [{\"serial\": \"a\", \"state\": \"unauthorized\"}]}}"),
                 QString("unauthorized"));
        QCOMPARE(state("{\"adb\": {\"available\": false, \"devices\": []}}"), QString("noadb"));
        QCOMPARE(state("{\"adb\": {\"available\": true, \"devices\": []}}"), QString("none"));
        // Over Tailscale: no adb device, but the phone checked in.
        QCOMPARE(state("{\"adb\": {\"available\": true, \"devices\": []}, \"phone_ai\": {\"paired_recently\": true}}"),
                 QString("linked"));
    }

    void companionAnswersAndLinksThePhone() {
        FakeCompanion fake;
        QVERIFY(fake.listen(QHostAddress::LocalHost));
        Companion::Config config;
        config.base = fake.url();
        config.systemctl = "/nonexistent/systemctl";
        Companion companion(config);
        companion.refresh();
        QTRY_COMPARE(companion.state(), QString("running"));
        QCOMPARE(companion.version(), QString("9.9.9"));

        companion.linkPhone();
        QVERIFY(companion.linking());
        QTRY_COMPARE(companion.message(), QString("USB link ready"));
        QVERIFY(!companion.linking());
        QVERIFY(fake.asked.contains("/local/adb/forward"));
        QVERIFY(fake.headerSeen);
    }

    void companionStartsThroughSystemdThenWaits() {
        QTemporaryDir dir;
        // A systemctl that records its arguments and succeeds.
        const QString systemctl = dir.filePath("systemctl");
        QVERIFY(write(systemctl, "#!/bin/bash\necho \"$@\" >> '" + dir.filePath("calls").toUtf8() + "'\n"));
        QFile::setPermissions(systemctl, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);

        Companion::Config config;
        config.base = deadUrl();
        config.systemctl = systemctl;
        config.script = dir.filePath("blacklab_desktop.py");
        config.attempts = 3;
        config.retryMs = 20;
        Companion companion(config);
        companion.refresh();
        QTRY_COMPARE(companion.state(), QString("failed"));
        QCOMPARE(companion.error(), QString("unreachable"));
        QCOMPARE(companion.errorDetail(), QString("journalctl --user -u blacklab-desktop.service"));
        QFile calls(dir.filePath("calls"));
        QVERIFY(calls.open(QIODevice::ReadOnly));
        QCOMPARE(calls.readAll().trimmed(), QByteArray("--user start blacklab-desktop.service"));
    }

    void companionWithoutAServiceOrScriptSaysSo() {
        Companion::Config config;
        config.base = deadUrl();
        config.systemctl = "/bin/false";
        config.script = "/nonexistent/blacklab_desktop.py";
        Companion companion(config);
        companion.refresh();
        QTRY_COMPARE(companion.state(), QString("failed"));
        QCOMPARE(companion.error(), QString("missing"));
        QCOMPARE(companion.errorDetail(), config.script);
    }

    void companionStartsTheScriptWhenThereIsNoService() {
        QTemporaryDir dir;
        // A "python" that leaves a mark, standing in for the companion.
        const QString python = dir.filePath("python3");
        QVERIFY(write(python, "#!/bin/bash\necho \"$1\" > '" + dir.filePath("ran").toUtf8() + "'\n"));
        QFile::setPermissions(python, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);
        QVERIFY(write(dir.filePath("blacklab_desktop.py"), "# fake\n"));

        Companion::Config config;
        config.base = deadUrl();
        config.systemctl = "/bin/false";
        config.python = python;
        config.script = dir.filePath("blacklab_desktop.py");
        config.attempts = 3;
        config.retryMs = 20;
        Companion companion(config);
        companion.refresh();
        QTRY_VERIFY(QFile::exists(dir.filePath("ran")));
        QTRY_COMPARE(companion.state(), QString("failed"));
    }

    void webThemeFollowsThePalette() {
        const QVariantMap dark{{"background", QColor("#1a1b26")}, {"foreground", QColor("#a9b1d6")},
                               {"accent", QColor("#7aa2f7")}, {"red", QColor("#f7768e")}};
        const QString css = WebTheme::css(dark, QColor("black"), false, 0);
        QVERIFY(css.contains("--bg: #1a1b26 !important;"));
        QVERIFY(css.contains("--text: #a9b1d6 !important;"));
        QVERIFY(css.contains("--accent: #7aa2f7 !important;"));
        QVERIFY(css.contains("--accent-ink: #000000 !important;"));
        QVERIFY(css.contains("--danger: #f7768e !important;"));
        QVERIFY(css.contains("--radius: 0px !important;"));
        QVERIFY(css.contains("color-scheme: dark !important;"));
        // Corners: the window's rounding, the small ones capped at 4.
        QVERIFY(WebTheme::css(dark, QColor("black"), false, 10).contains("--radius-sm: 4px !important;"));
        QVERIFY(WebTheme::css(dark, QColor("black"), true, 0).contains("color-scheme: light !important;"));

        // The stylesheet travels JSON-quoted, so a quote in it can't break the script.
        const QString script = WebTheme::scriptFor("a { content: \"'</style>\"; }", true);
        QVERIFY(script.contains("[\"a { content: \\\"'</style>\\\"; }\"]"));
        QVERIFY(script.contains("'light'"));
    }

    void webThemeRebuildsWhenTheThemeChanges() {
        QTemporaryDir dir;
        QDir().mkpath(dir.filePath("theme"));
        QVERIFY(write(dir.filePath("theme/colors.toml"), "accent = \"#112233\"\n"));
        Theme theme(dir.path());
        WebTheme web(&theme);
        QVERIFY(web.script().contains("#112233"));
        QSignalSpy changed(&web, &WebTheme::changed);
        QVERIFY(write(dir.filePath("theme/colors.toml"), "accent = \"#445566\"\n"));
        QTRY_VERIFY(web.script().contains("#445566"));
        QVERIFY(changed.count() >= 1);
    }

    void themeFallsBack() {
        QTemporaryDir dir;
        Theme theme(dir.path());
        QCOMPARE(theme.accent(), QColor("#FFD60A"));
        QCOMPARE(theme.accentForeground(), QColor("black"));
        QVERIFY(!theme.light());
        QCOMPARE(theme.radius(), 0);
    }

    void themeReadsThePalette() {
        QTemporaryDir dir;
        QVERIFY(QDir(dir.path()).mkpath("theme"));
        QVERIFY(write(dir.path() + "/theme/colors.toml", "mode = \"light\"\n"
                                                         "theme_type = \"dark\"\n"
                                                         "accent = \"#112233\"\n"
                                                         "bg = #fafafa # paper\n"
                                                         "foreground = '#202020'\n"
                                                         "color1 = \"#aa0000\"\n"));

        Theme theme(dir.path());
        QCOMPARE(theme.accent(), QColor("#112233"));
        QCOMPARE(theme.accentForeground(), QColor("white"));
        QCOMPARE(theme.background(), QColor("#fafafa"));
        QCOMPARE(theme.foreground(), QColor("#202020"));
        QCOMPARE(theme.colors().value("red").value<QColor>(), QColor("#aa0000"));
        QVERIFY(theme.light());
    }

    void themeAsksHyprlandAgainOnlyWhenItReloads() {
        // The fake Hyprland lives outside the theme directory, whose changes
        // the Theme also follows.
        QTemporaryDir dir, hypr;
        const QString command = fakeHyprctl(hypr.path());
        QVERIFY(write(hypr.filePath("response.json"), "{\"int\":4}"));
        QLocalServer events;
        QVERIFY(events.listen(hypr.filePath("events.sock")));

        // Once on start, and once more when the event socket connects.
        Theme theme(dir.path(), nullptr, command, events.fullServerName());
        QTRY_VERIFY(events.hasPendingConnections());
        QLocalSocket *hyprland = events.nextPendingConnection();
        QTRY_COMPARE(lines(hypr.filePath("calls")), 2);
        QTRY_COMPARE(theme.radius(), 4);

        QVERIFY(write(hypr.filePath("response.json"), "{\"int\":10}"));
        QTest::qWait(300);
        QCOMPARE(lines(hypr.filePath("calls")), 2);
        // Events arrive in pieces; only a whole configreloaded line counts.
        hyprland->write("activewindow>>kitty,~\nconfigrel");
        hyprland->flush();
        QTest::qWait(100);
        QCOMPARE(lines(hypr.filePath("calls")), 2);
        hyprland->write("oaded>>\n");
        QTRY_COMPARE(theme.radius(), 10);
        QCOMPARE(lines(hypr.filePath("calls")), 3);
    }

    void themeReachesHyprlandOnceItListens() {
        QTemporaryDir dir, hypr;
        const QString command = fakeHyprctl(hypr.path());
        QVERIFY(write(hypr.filePath("response.json"), "{\"int\":4}"));
        Theme theme(dir.path(), nullptr, command, hypr.filePath("events.sock"));
        QTRY_COMPARE(theme.radius(), 4);

        QVERIFY(write(hypr.filePath("response.json"), "{\"int\":8}"));
        QLocalServer events;
        QVERIFY(events.listen(hypr.filePath("events.sock")));
        QTRY_VERIFY_WITH_TIMEOUT(events.hasPendingConnections(), 5000);
        QTRY_COMPARE(theme.radius(), 8);
    }

    void translatorFallsBackToEnglish() {
        QTemporaryDir dir;
        Translator translator(dir.path() + "/language", dir.path());
        QCOMPARE(translator.language(), QString("en"));
        QVERIFY(translator.translate("Main", "Save").isNull());
    }

    void translatorFollowsTheLanguageFile() {
        QTemporaryDir dir;
        QVERIFY(write(dir.path() + "/language", "pt-BR\n"));
        QVERIFY(write(dir.path() + "/pt.json", "{\"Save\": \"Guardar\", \"Open\": \"Abrir\"}"));
        QVERIFY(write(dir.path() + "/pt-BR.json", "{\"Save\": \"Salvar\"}"));

        Translator translator(dir.path() + "/language", dir.path());
        QCOMPARE(translator.language(), QString("pt-BR"));
        QCOMPARE(translator.translate("Main", "Save"), QString("Salvar"));
        QCOMPARE(translator.translate("Main", "Open"), QString("Abrir"));
        QVERIFY(translator.translate("Main", "Quit").isNull());
    }

    void translatorSeesAFirstPick() {
        // Before the first pick there is no ~/.config/omarchy to watch.
        QTemporaryDir dir;
        QVERIFY(write(dir.path() + "/da.json", "{\"Save\": \"Gem\"}"));
        Translator translator(dir.path() + "/omarchy/language", dir.path());
        QVERIFY(QDir(dir.path()).mkpath("omarchy"));
        QVERIFY(write(dir.path() + "/omarchy/language", "da\n"));
        QTRY_COMPARE(translator.translate("Main", "Save"), QString("Gem"));
    }

    void translatorPicksPluralForms() {
        QTemporaryDir dir;
        QVERIFY(write(dir.path() + "/language", "ru\n"));
        QVERIFY(write(dir.path() + "/en.json", "{\"%n clips\": {\"one\": \"%n clip\", \"other\": \"%n clips\"},\n" "                                                   \"%n files\": {\"one\": \"%n file\", \"other\": \"%n files\"}}"));
        QVERIFY(write(dir.path() + "/ru.json", "{\"%n clips\": {\"one\": \"%n клип\", \"few\": \"%n клипа\", \"many\": \"%n клипов\", \"other\": \"%n клипа\"}}"));

        Translator translator(dir.path() + "/language", dir.path());
        QCOMPARE(translator.translate("Main", "%n clips", nullptr, 21), QString("%n клип"));
        QCOMPARE(translator.translate("Main", "%n clips", nullptr, 22), QString("%n клипа"));
        QCOMPARE(translator.translate("Main", "%n clips", nullptr, 25), QString("%n клипов"));
        // An untranslated counted string falls back to English, with English rules.
        QCOMPARE(translator.translate("Main", "%n files", nullptr, 21), QString("%n files"));
    }

    void englishCatalogListsEveryString() {
        // en.json is what translators work from: every text the sources
        // translate is in it, as itself or, when counted, as its English
        // plural forms, and nothing else is.
        const QString sources = QFileInfo(QFINDTESTDATA("../src/Main.qml")).absolutePath();
        QStringList problems;
        const QMap<QString, bool> used = translatables(sources, &problems);
        const QJsonObject english = readCatalog(sources + "/i18n/en.json");
        for (auto it = used.begin(); it != used.end(); ++it) {
            const QJsonValue value = english.value(it.key());
            if (value.isUndefined())
                problems << "missing from en.json: " + it.key();
            else if (it.value() && (value.toObject().keys() != QStringList{"one", "other"}
                                    || value.toObject().value("other").toString() != it.key()))
                problems << "counted, so needs its one and other forms: " + it.key();
            else if (!it.value() && value.toString() != it.key())
                problems << "should be itself: " + it.key();
        }
        for (const QString &key : english.keys())
            if (!used.contains(key))
                problems << "in en.json but no source translates it: " + key;
        QVERIFY2(problems.isEmpty(), qPrintable(problems.join('\n')));
    }

    void catalogsMatchTheEnglishOne() {
        // A catalog may lack a string (it shows in English meanwhile), but what
        // it has translates something in en.json, with the same placeholders,
        // and a counted string has every form its language uses.
        const QString folder = QFileInfo(QFINDTESTDATA("../src/i18n/en.json")).absolutePath();
        const QJsonObject english = readCatalog(folder + "/en.json");
        QStringList problems;
        for (const QFileInfo &file : QDir(folder).entryInfoList({"*.json"}, QDir::Files)) {
            const QString code = file.completeBaseName();
            const QJsonObject catalog = readCatalog(file.filePath());
            if (catalog.isEmpty())
                problems << code + ": not a JSON object, or empty";
            // Some languages reach a form only at a million ("many" in French).
            QSet<QString> categories{"other", Translator::pluralCategory(code, 1000000)};
            for (long long n = 0; n <= 1000; ++n)
                categories << Translator::pluralCategory(code, n);
            for (auto it = catalog.begin(); it != catalog.end(); ++it) {
                const QString where = code + ": " + it.key() + ": ";
                const QJsonValue source = english.value(it.key());
                if (source.isUndefined()) {
                    problems << where + "not in en.json";
                } else if (source.isString()) {
                    if (!it.value().isString() || it.value().toString().isEmpty())
                        problems << where + "needs a translation";
                    else if (placeholders(it.value().toString()) != placeholders(it.key()))
                        problems << where + "has other placeholders than the English";
                } else {
                    const QJsonObject forms = it.value().toObject();
                    const QStringList wanted = placeholders(source.toObject().value("other").toString());
                    for (const QString &category : categories)
                        if (forms.value(category).toString().isEmpty())
                            problems << where + "needs its " + category + " form";
                    // A form other than "other" may say its number in words.
                    for (auto form = forms.begin(); form != forms.end(); ++form) {
                        const QStringList has = placeholders(form.value().toString());
                        QStringList needed = wanted;
                        if (form.key() != "other")
                            needed.removeIf([&](const QString &p) { return p.endsWith('n') && !has.contains(p); });
                        if (has != needed)
                            problems << where + form.key() + " has other placeholders than the English";
                    }
                }
            }
        }
        QVERIFY2(problems.isEmpty(), qPrintable(problems.join('\n')));
    }

    void windowLoadsAndAnswersTheKeyboard() {
        // A temp language and theme, so the test never depends on the desktop's.
        QTemporaryDir dir;
        Translator translator(dir.path() + "/language");
        QCoreApplication::installTranslator(&translator);
        Theme theme(dir.path());
        WebTheme webTheme(&theme);
        Companion::Config config;
        config.base = deadUrl();
        config.systemctl = "/bin/false";
        config.script = "/nonexistent/blacklab_desktop.py";
        Companion companion(config);

        QQmlApplicationEngine engine;
        QStringList warnings;
        connect(&engine, &QQmlEngine::warnings, this, [&](const QList<QQmlError> &errors) {
            for (const auto &error : errors)
                warnings << error.toString();
        });
        engine.rootContext()->setContextProperty("translator", &translator);
        engine.rootContext()->setContextProperty("theme", &theme);
        engine.rootContext()->setContextProperty("companion", &companion);
        engine.rootContext()->setContextProperty("webTheme", &webTheme);
        engine.load(QUrl("qrc:/Main.qml"));
        QVERIFY(!engine.rootObjects().isEmpty());
        auto *window = qobject_cast<QQuickWindow *>(engine.rootObjects().first());
        QVERIFY(window);
        QVERIFY(QTest::qWaitForWindowExposed(window));
        window->requestActivate();
        QVERIFY(QTest::qWaitForWindowActive(window));

        // No companion: it says so in the window, in words, with a way to try again.
        companion.refresh();
        QTRY_COMPARE(companion.state(), QString("failed"));
        auto *title = item(window->contentItem(), "noticeTitle");
        auto *detail = item(window->contentItem(), "noticeDetail");
        auto *retry = item(window->contentItem(), "retryButton");
        QVERIFY(title && detail && retry);
        QCOMPARE(title->property("text").toString(), QString("The BlackLab companion isn't running"));
        QVERIFY(detail->property("text").toString().contains("/nonexistent/blacklab_desktop.py"));
        QVERIFY(retry->isVisible());
        // The caption reads on the accent: black on the fallback yellow.
        QCOMPARE(retry->property("contentItem").value<QQuickItem *>()->property("color").value<QColor>(),
                 theme.accentForeground());
        QCOMPARE(item(window->contentItem(), "companionChip")->property("text").toString(), QString("Companion stopped"));
        QVERIFY(!item(window->contentItem(), "phoneChip")->isVisible());
        // Ctrl+L does nothing until there is a companion to ask.
        QTest::keyClick(window, Qt::Key_L, Qt::ControlModifier);
        QVERIFY(!companion.linking());

        auto *help = window->findChild<QObject *>("help");
        QTest::keyClick(window, Qt::Key_F1);
        QTRY_VERIFY(help->property("opened").toBool());
        // A Material popup animates out: `opened` drops at once, `visible` after.
        QTest::keyClick(window, Qt::Key_Escape);
        QTRY_VERIFY(!help->property("visible").toBool());

        QVERIFY2(warnings.isEmpty(), qPrintable(warnings.join('\n')));
        QCoreApplication::removeTranslator(&translator);
    }
};

QTEST_MAIN(BlackLabTests)
#include "blacklab_tests.moc"
