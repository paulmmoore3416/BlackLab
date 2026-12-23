import QtQuick
import QtQuick.Controls
import QtQuick.Controls.Material
import QtQuick.Layouts

// A dot and a few words: how one part of BlackLab is doing.
Rectangle {
    id: chip
    property string text
    // ok, warn, bad, busy or off.
    property string tone: "off"

    implicitWidth: row.implicitWidth + 20
    implicitHeight: 26
    radius: Math.min(4, theme.radius)
    color: Qt.tint(theme.background, Qt.alpha(theme.foreground, 0.08))

    readonly property color dot: tone === "ok" ? (theme.colors.green || theme.accent)
        : tone === "warn" ? (theme.colors.yellow || theme.accent)
        : tone === "bad" ? (theme.colors.red || theme.accent)
        : tone === "busy" ? theme.accent
        : Qt.tint(theme.background, Qt.alpha(theme.foreground, 0.4))

    RowLayout {
        id: row
        anchors.centerIn: parent
        spacing: 7

        Rectangle {
            Layout.preferredWidth: 8
            Layout.preferredHeight: 8
            radius: 4
            color: chip.dot
        }
        Label {
            text: chip.text
            font.pixelSize: 12
            elide: Text.ElideRight
            Layout.maximumWidth: 260
        }
    }
}
