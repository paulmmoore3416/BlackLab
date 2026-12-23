#pragma once

#include <QJsonObject>
#include <QNetworkAccessManager>
#include <QObject>
#include <QProcess>
#include <QTimer>
#include <QUrl>

// The BlackLab Desktop companion (desktop/companion/blacklab_desktop.py) is the
// brain: the phone link, the desktop AI, sync and the web UI on 127.0.0.1:8770.
// This keeps it running for the window and reports what it says about itself.
class Companion : public QObject {
    Q_OBJECT
    // checking, starting, running or failed.
    Q_PROPERTY(QString state READ state NOTIFY changed)
    // Why it failed, as a code the window words in the user's language: missing
    // (no blacklab_desktop.py), spawn (python wouldn't run) or unreachable
    // (started, but never answered). errorDetail is the path it concerns.
    Q_PROPERTY(QString error READ error NOTIFY changed)
    Q_PROPERTY(QString errorDetail READ errorDetail NOTIFY changed)
    Q_PROPERTY(QString version READ version NOTIFY changed)
    Q_PROPERTY(QUrl url READ url CONSTANT)
    // noadb, none, unauthorized, connected (on USB or Wireless debugging) or
    // linked (BlackLab on the phone checked in within the last ten minutes).
    Q_PROPERTY(QString phoneState READ phoneState NOTIFY changed)
    Q_PROPERTY(QString phone READ phone NOTIFY changed)
    Q_PROPERTY(QString model READ model NOTIFY changed)
    Q_PROPERTY(bool claude READ claude NOTIFY changed)
    Q_PROPERTY(int localModels READ localModels NOTIFY changed)
    // The answer to the last Link phone, shown until the next one.
    Q_PROPERTY(QString message READ message NOTIFY changed)
    Q_PROPERTY(bool linking READ linking NOTIFY changed)
    // Checks every few seconds only while the window is in front.
    Q_PROPERTY(bool watching READ watching WRITE setWatching NOTIFY changed)

public:
    struct Config {
        QUrl base = QUrl("http://127.0.0.1:8770/");
        QString script;  // blacklab_desktop.py
        QString python = "python3";
        QString systemctl = "systemctl";
        QString service = "blacklab-desktop.service";
        QString log;  // where a companion started without systemd writes
        int attempts = 40;
        int retryMs = 300;
        int watchMs = 5000;
    };

    struct Status {
        QString version;
        QString phoneState = "none";
        QString phone;
        QString model;
        bool claude = false;
        int localModels = 0;
    };
    static Status parseStatus(const QJsonObject &status);

    explicit Companion(Config config, QObject *parent = nullptr);

    QString state() const { return m_state; }
    QString error() const { return m_error; }
    QString errorDetail() const { return m_errorDetail; }
    QString version() const { return m_status.version; }
    QUrl url() const { return m_config.base; }
    QString phoneState() const { return m_status.phoneState; }
    QString phone() const { return m_status.phone; }
    QString model() const { return m_status.model; }
    bool claude() const { return m_status.claude; }
    int localModels() const { return m_status.localModels; }
    QString message() const { return m_message; }
    bool linking() const { return m_linking; }
    bool watching() const { return m_watch.isActive(); }
    void setWatching(bool watching);

    // Asks the companion how it is, and starts it the first time it doesn't answer.
    Q_INVOKABLE void refresh();
    Q_INVOKABLE void start();
    Q_INVOKABLE void restart();
    // Forwards the phone's port and lets it reach this computer (adb forward and reverse).
    Q_INVOKABLE void linkPhone();

signals:
    void changed();

private:
    void check(bool startIfDown);
    void startDirectly();
    void waitForIt();
    void setState(const QString &state, const QString &error = {}, const QString &detail = {});
    QNetworkRequest request(const QString &path) const;

    Config m_config;
    QNetworkAccessManager m_net;
    Status m_status;
    QString m_state = "checking";
    QString m_error;
    QString m_errorDetail;
    QString m_message;
    bool m_linking = false;
    bool m_triedStart = false;
    bool m_viaSystemd = false;  // so a failure points at the journal rather than companion.log
    bool m_checking = false;
    int m_waited = 0;
    QProcess m_systemctl;
    QTimer m_retry;
    QTimer m_watch;
};
