#include "companion.h"

#include <QFileInfo>
#include <QJsonArray>
#include <QJsonDocument>
#include <QNetworkReply>
#include <QNetworkRequest>

Companion::Companion(Config config, QObject *parent) : QObject(parent), m_config(std::move(config)) {
    m_retry.setInterval(m_config.retryMs);
    connect(&m_retry, &QTimer::timeout, this, &Companion::waitForIt);
    m_watch.setInterval(m_config.watchMs);
    connect(&m_watch, &QTimer::timeout, this, [this] { check(false); });

    connect(&m_systemctl, &QProcess::finished, this, [this](int code, QProcess::ExitStatus status) {
        // A user without the service (desktop/omarchy/install.sh not run) gets
        // the companion started directly instead, so the window still works.
        m_viaSystemd = status == QProcess::NormalExit && code == 0;
        if (!m_viaSystemd)
            startDirectly();
        if (m_state == "starting") {
            m_waited = 0;
            m_retry.start();
        }
    });
    connect(&m_systemctl, &QProcess::errorOccurred, this, [this](QProcess::ProcessError error) {
        if (error != QProcess::FailedToStart)
            return;
        m_viaSystemd = false;
        startDirectly();
        if (m_state == "starting") {
            m_waited = 0;
            m_retry.start();
        }
    });
}

Companion::Status Companion::parseStatus(const QJsonObject &status) {
    Status s;
    s.version = status.value("version").toString();
    s.model = status.value("model").toString();
    s.claude = status.value("claude").toBool();
    s.localModels = int(status.value("ollama").toArray().size());

    const QJsonObject phoneAi = status.value("phone_ai").toObject();
    const bool checkedIn = phoneAi.value("paired_recently").toBool();
    s.phone = phoneAi.value("phone").toString();

    const QJsonObject adb = status.value("adb").toObject();
    QString attached, unauthorized;
    for (const QJsonValue &value : adb.value("devices").toArray()) {
        const QJsonObject device = value.toObject();
        if (device.value("emulator").toBool())
            continue;
        const QString name = device.value("model").toString().isEmpty() ? device.value("serial").toString()
                                                                          : device.value("model").toString();
        if (device.value("state").toString() == "device" && attached.isEmpty())
            attached = name;
        else if (device.value("state").toString() == "unauthorized" && unauthorized.isEmpty())
            unauthorized = name;
    }

    if (!attached.isEmpty()) {
        s.phoneState = checkedIn ? "linked" : "connected";
        if (s.phone.isEmpty())
            s.phone = attached;
    } else if (!unauthorized.isEmpty()) {
        s.phoneState = "unauthorized";
        s.phone = unauthorized;
    } else if (checkedIn) {
        // Reached over Tailscale or Wi-Fi rather than adb.
        s.phoneState = "linked";
    } else {
        s.phoneState = adb.contains("available") && !adb.value("available").toBool() ? "noadb" : "none";
    }
    return s;
}

QNetworkRequest Companion::request(const QString &path) const {
    QNetworkRequest request(m_config.base.resolved(QUrl(path)));
    // The companion only answers its own UI: this header, our Host, and no
    // foreign Origin (guards.ui_request_ok).
    request.setRawHeader("X-BlackLab", "1");
    request.setTransferTimeout(4000);
    return request;
}

void Companion::setState(const QString &state, const QString &error, const QString &detail) {
    if (m_state == state && m_error == error && m_errorDetail == detail)
        return;
    m_state = state;
    m_error = error;
    m_errorDetail = detail;
    emit changed();
}

void Companion::setWatching(bool watching) {
    if (watching == m_watch.isActive())
        return;
    if (watching) {
        m_watch.start();
        check(false);
    } else {
        m_watch.stop();
    }
    emit changed();
}

void Companion::refresh() { check(true); }

void Companion::check(bool startIfDown) {
    if (m_checking || m_state == "starting")
        return;
    m_checking = true;
    QNetworkReply *reply = m_net.get(request("local/status"));
    connect(reply, &QNetworkReply::finished, this, [this, reply, startIfDown] {
        reply->deleteLater();
        m_checking = false;
        const QJsonObject body = QJsonDocument::fromJson(reply->readAll()).object();
        if (reply->error() == QNetworkReply::NoError && body.value("companion").toBool()) {
            m_status = parseStatus(body);
            m_state = "running";
            m_error.clear();
            m_errorDetail.clear();
            emit changed();
            return;
        }
        // Down: start it the first time, and again if it was running a moment
        // ago (systemd restarts it too; starting twice is harmless). After a
        // failed start it waits for Try again.
        if ((startIfDown && !m_triedStart) || m_state == "running" || m_state == "checking")
            start();
    });
}

void Companion::start() {
    m_triedStart = true;
    m_retry.stop();
    setState("starting");
    if (m_systemctl.state() != QProcess::NotRunning)
        return;
    m_systemctl.start(m_config.systemctl, {"--user", "start", m_config.service});
}

void Companion::restart() {
    m_triedStart = true;
    m_retry.stop();
    setState("starting");
    if (m_systemctl.state() != QProcess::NotRunning)
        return;
    m_systemctl.start(m_config.systemctl, {"--user", "restart", m_config.service});
}

void Companion::startDirectly() {
    if (m_config.script.isEmpty() || !QFileInfo(m_config.script).isFile()) {
        m_retry.stop();
        setState("failed", "missing", m_config.script);
        return;
    }
    QProcess process;
    process.setProgram(m_config.python);
    process.setArguments({m_config.script});
    process.setWorkingDirectory(QFileInfo(m_config.script).absolutePath());
    if (!m_config.log.isEmpty()) {
        process.setStandardOutputFile(m_config.log, QIODevice::Append);
        process.setStandardErrorFile(m_config.log, QIODevice::Append);
    }
    if (!process.startDetached()) {
        m_retry.stop();
        setState("failed", "spawn", m_config.python);
    }
}

void Companion::waitForIt() {
    if (m_state != "starting") {
        m_retry.stop();
        return;
    }
    if (m_checking)
        return;
    if (++m_waited > m_config.attempts) {
        m_retry.stop();
        setState("failed", "unreachable",
                 m_viaSystemd ? QString("journalctl --user -u %1").arg(m_config.service) : m_config.log);
        return;
    }
    m_checking = true;
    QNetworkReply *reply = m_net.get(request("local/status"));
    connect(reply, &QNetworkReply::finished, this, [this, reply] {
        reply->deleteLater();
        m_checking = false;
        const QJsonObject body = QJsonDocument::fromJson(reply->readAll()).object();
        if (m_state != "starting" || reply->error() != QNetworkReply::NoError || !body.value("companion").toBool())
            return;
        m_retry.stop();
        m_status = parseStatus(body);
        setState("running");
        emit changed();
    });
}

void Companion::linkPhone() {
    if (m_linking || m_state != "running")
        return;
    m_linking = true;
    m_message.clear();
    emit changed();
    QNetworkRequest req = request("local/adb/forward");
    req.setHeader(QNetworkRequest::ContentTypeHeader, "application/json");
    QNetworkReply *reply = m_net.post(req, QByteArray(R"({"port": 8765})"));
    connect(reply, &QNetworkReply::finished, this, [this, reply] {
        reply->deleteLater();
        const QJsonObject body = QJsonDocument::fromJson(reply->readAll()).object();
        // The companion words the outcome itself ("Unlock the phone and tap
        // Allow…"), so it is shown as it comes.
        m_message = body.value("message").toString();
        if (m_message.isEmpty())
            m_message = reply->errorString();
        m_linking = false;
        emit changed();
        check(false);
    });
}
