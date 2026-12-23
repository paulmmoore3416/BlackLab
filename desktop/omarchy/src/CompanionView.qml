import QtQuick
import QtWebEngine

// The BlackLab Desktop UI the companion serves, with the Omarchy palette laid
// over it. Kept out of Main.qml so the window opens, and its tests run,
// without starting a browser engine.
WebEngineView {
    id: view
    objectName: "companionView"
    url: companion.url
    backgroundColor: theme.background

    // A profile of its own on disk: the page keeps its settings, sign-ins and
    // history between runs, apart from any browser.
    WebEngineProfilePrototype {
        id: blacklabProfile
        storageName: "blacklab"
    }
    profile: blacklabProfile.instance()

    function sameSite(url) {
        const own = new URL(companion.url.toString())
        const other = new URL(url.toString())
        return other.protocol === own.protocol && other.host === own.host
    }

    function applyTheme() {
        view.userScripts.collection = [{
            name: "omarchy-theme",
            sourceCode: webTheme.script,
            injectionPoint: WebEngineScript.DocumentReady,
            worldId: WebEngineScript.MainWorld,
            runsOnSubFrames: false
        }]
        view.runJavaScript(webTheme.script)
    }

    Component.onCompleted: applyTheme()
    onLoadingChanged: function(request) {
        if (request.status === WebEngineView.LoadFailedStatus)
            console.warn("BlackLab: the page didn't load:", request.errorString)
        else if (request.status === WebEngineView.LoadSucceededStatus && Qt.application.arguments.indexOf("--debug-page") >= 0)
            console.info("BlackLab: page loaded", request.url)
    }
    Connections {
        target: webTheme
        function onChanged() { view.applyTheme() }
    }

    // Links out of BlackLab (Google sign-in, docs, Teams) open in the browser;
    // the window stays on the companion.
    onNavigationRequested: function(request) {
        if (!view.sameSite(request.url) && request.url.toString().startsWith("http")) {
            request.reject()
            Qt.openUrlExternally(request.url)
        }
    }
    onNewWindowRequested: function(request) {
        Qt.openUrlExternally(request.requestedUrl)
    }

    // Voice (Talk, dictation) needs the microphone; only BlackLab's own page gets it.
    onPermissionRequested: function(permission) {
        if (view.sameSite(permission.origin))
            permission.grant()
        else
            permission.deny()
    }
}
