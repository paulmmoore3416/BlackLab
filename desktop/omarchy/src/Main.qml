import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

ApplicationWindow {
    id: win
    width: 1360
    height: 880
    minimumWidth: 760
    minimumHeight: 520
    visible: true
    title: "BlackLab"
    color: theme.background

    Material.theme: theme.light ? Material.Light : Material.Dark
    Material.accent: theme.accent
    Material.background: theme.background
    Material.foreground: theme.foreground

    readonly property bool rightToLeft: Qt.application.layoutDirection === Qt.RightToLeft
    readonly property bool running: companion.state === "running"
    readonly property color barColor: Qt.tint(theme.background, Qt.alpha(theme.foreground, 0.04))
    readonly property color lineColor: Qt.tint(theme.background, Qt.alpha(theme.foreground, 0.15))

    // Checks the companion every few seconds only while the window is in front.
    onActiveChanged: companion.watching = active

    // The page below takes typing, so every shortcut has a modifier or a
    // function key, and none of them is one the BlackLab UI uses (Ctrl+K).
    Shortcut { sequences: ["F1", "Ctrl+?"]; onActivated: help.opened ? help.close() : help.open() }
    Shortcut { sequence: "Ctrl+Q"; onActivated: Qt.quit() }
    Shortcut { sequences: ["Ctrl+R", "F5"]; enabled: win.running; onActivated: webLoader.item && webLoader.item.reload() }
    Shortcut { sequence: "Ctrl+L"; enabled: win.running; onActivated: companion.linkPhone() }
    Shortcut { sequence: "Ctrl+Shift+R"; onActivated: companion.restart() }
    Shortcut { sequence: "Ctrl+B"; onActivated: Qt.openUrlExternally(companion.url) }

    Item {
        anchors.fill: parent
        LayoutMirroring.enabled: win.rightToLeft
        LayoutMirroring.childrenInherit: true

        ColumnLayout {
            anchors.fill: parent
            spacing: 0

            Rectangle {
                Layout.fillWidth: true
                Layout.preferredHeight: 44
                color: win.barColor

                RowLayout {
                    anchors.fill: parent
                    anchors.leftMargin: 14
                    anchors.rightMargin: 8
                    spacing: 10

                    Rectangle {
                        Layout.preferredWidth: 10
                        Layout.preferredHeight: 10
                        radius: 5
                        color: theme.accent
                    }
                    Label {
                        text: "BlackLab"
                        font.bold: true
                        font.pixelSize: 15
                    }

                    Item { Layout.fillWidth: true }

                    StatusChip {
                        objectName: "companionChip"
                        tone: win.running ? "ok" : companion.state === "failed" ? "bad" : "busy"
                        text: win.running ? qsTr("Companion %1").arg(companion.version)
                            : companion.state === "failed" ? qsTr("Companion stopped")
                            : companion.state === "starting" ? qsTr("Starting the companion…")
                            : qsTr("Checking…")
                    }
                    StatusChip {
                        objectName: "phoneChip"
                        visible: win.running
                        tone: companion.phoneState === "linked" ? "ok"
                            : companion.phoneState === "connected" || companion.phoneState === "unauthorized" ? "warn"
                            : "off"
                        text: companion.phoneState === "linked" ? qsTr("%1 linked").arg(companion.phone || qsTr("Phone"))
                            : companion.phoneState === "connected" ? qsTr("%1 on USB").arg(companion.phone)
                            : companion.phoneState === "unauthorized" ? qsTr("Allow USB debugging on the phone")
                            : companion.phoneState === "noadb" ? qsTr("adb not found")
                            : qsTr("No phone")
                    }
                    StatusChip {
                        objectName: "aiChip"
                        visible: win.running
                        tone: companion.model !== "" || companion.claude ? "ok" : "off"
                        text: companion.model !== "" ? companion.model
                            : companion.claude ? "Claude"
                            : qsTr("No desktop AI")
                    }

                    ToolButton {
                        objectName: "linkButton"
                        text: companion.linking ? qsTr("Linking…") : qsTr("Link phone")
                        enabled: win.running && !companion.linking
                        focusPolicy: Qt.NoFocus
                        Material.roundedScale: theme.radius
                        onClicked: companion.linkPhone()
                    }
                    ToolButton {
                        text: "?"
                        focusPolicy: Qt.NoFocus
                        Material.roundedScale: theme.radius
                        onClicked: help.open()
                    }
                }
            }

            Rectangle {
                Layout.fillWidth: true
                Layout.preferredHeight: 1
                color: win.lineColor
            }

            Item {
                Layout.fillWidth: true
                Layout.fillHeight: true

                // The web view is created only once the companion answers, so
                // the window opens at once and the page never shows an error.
                Loader {
                    id: webLoader
                    anchors.fill: parent
                    active: win.running
                    source: "qrc:/CompanionView.qml"
                }

                ColumnLayout {
                    objectName: "notice"
                    anchors.centerIn: parent
                    width: Math.min(parent.width - 64, 560)
                    visible: !win.running
                    spacing: 16

                    BusyIndicator {
                        Layout.alignment: Qt.AlignHCenter
                        running: companion.state !== "failed"
                        visible: running
                    }
                    Label {
                        objectName: "noticeTitle"
                        Layout.fillWidth: true
                        horizontalAlignment: Text.AlignHCenter
                        wrapMode: Text.Wrap
                        font.pixelSize: 20
                        font.bold: true
                        text: companion.state === "failed" ? qsTr("The BlackLab companion isn't running")
                                                           : qsTr("Starting the BlackLab companion…")
                    }
                    Label {
                        objectName: "noticeDetail"
                        Layout.fillWidth: true
                        horizontalAlignment: Text.AlignHCenter
                        wrapMode: Text.Wrap
                        opacity: 0.75
                        text: companion.error === "missing" ? qsTr("Can't find it at %1. Set BLACKLAB_ROOT to your BlackLab checkout.").arg(companion.errorDetail)
                            : companion.error === "spawn" ? qsTr("Couldn't run %1 to start it.").arg(companion.errorDetail)
                            : companion.error === "unreachable" ? qsTr("It was started but never answered. See %1").arg(companion.errorDetail)
                            : qsTr("It links your phone, runs the desktop AI and serves this window.")
                    }
                    Button {
                        id: retryButton
                        objectName: "retryButton"
                        Layout.alignment: Qt.AlignHCenter
                        visible: companion.state === "failed"
                        text: qsTr("Try again")
                        highlighted: true
                        focusPolicy: Qt.NoFocus
                        Material.roundedScale: theme.radius
                        onClicked: companion.start()
                        contentItem: Label {
                            text: retryButton.text
                            font: retryButton.font
                            color: theme.accentForeground
                            horizontalAlignment: Text.AlignHCenter
                            verticalAlignment: Text.AlignVCenter
                        }
                    }
                }

                // The companion's answer to Link phone, for a few seconds.
                Rectangle {
                    id: toast
                    objectName: "toast"
                    anchors.horizontalCenter: parent.horizontalCenter
                    anchors.bottom: parent.bottom
                    anchors.bottomMargin: 20
                    width: Math.min(toastText.implicitWidth + 32, parent.width - 40)
                    height: toastText.implicitHeight + 20
                    radius: Math.min(4, theme.radius)
                    color: win.barColor
                    border.color: win.lineColor
                    visible: false

                    Label {
                        id: toastText
                        anchors.fill: parent
                        anchors.margins: 10
                        anchors.leftMargin: 16
                        anchors.rightMargin: 16
                        wrapMode: Text.Wrap
                        text: companion.message
                    }
                    Timer {
                        id: toastTimer
                        interval: 6000
                        onTriggered: toast.visible = false
                    }
                    Connections {
                        target: companion
                        function onChanged() {
                            if (companion.message !== "" && !companion.linking && toastText.text !== toast.shown) {
                                toast.shown = toastText.text
                                toast.visible = true
                                toastTimer.restart()
                            }
                            if (companion.linking)
                                toast.shown = ""
                        }
                    }
                    property string shown: ""
                }
            }
        }
    }

    Popup {
        id: help
        objectName: "help"
        anchors.centerIn: Overlay.overlay
        modal: true
        focus: true
        padding: 24
        background: Rectangle {
            color: theme.background
            border.color: theme.colors.selection
            radius: theme.radius
        }

        ColumnLayout {
            spacing: 8
            LayoutMirroring.enabled: win.rightToLeft
            LayoutMirroring.childrenInherit: true

            Repeater {
                model: [
                    { keys: "Ctrl+L", action: qsTr("Link the phone over USB") },
                    { keys: "Ctrl+R", action: qsTr("Reload the page") },
                    { keys: "Ctrl+Shift+R", action: qsTr("Restart the companion") },
                    { keys: "Ctrl+B", action: qsTr("Open in the web browser") },
                    { keys: "Ctrl+K", action: qsTr("Search BlackLab") },
                    { keys: "F1", action: qsTr("Show or hide the shortcuts") },
                    { keys: "Ctrl+Q", action: qsTr("Quit") }
                ]
                delegate: RowLayout {
                    required property var modelData
                    spacing: 24

                    Label {
                        Layout.preferredWidth: 110
                        text: modelData.keys
                        color: theme.accent
                        font.bold: true
                    }
                    Label { text: modelData.action }
                }
            }
        }
    }
}
