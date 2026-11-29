package org.meshtastic.aether.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private const val SYMBOL_VIEWPORT = 960f

// Icon tints the fill away, so only this ink's alpha matters; it is not a theme color.
internal fun symbol(name: String, pathData: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, SYMBOL_VIEWPORT, SYMBOL_VIEWPORT)
        .addPath(addPathNodes(pathData), fill = SolidColor(Color.Black))
        .build()

/**
 * The link chooser's icons: Material Symbols Rounded path data (Apache-2.0, see `NOTICE`), since the app takes no icon
 * library.
 */
internal object LinkIcons {
    /** Network, as meshtastic-android's transport selector draws it. */
    val Wifi: ImageVector by lazy {
        symbol(
            "Wifi",
            "M480,840q-42,0,-71,-29t-29,-71q0,-42,29,-71t71,-29q42,0,71,29t29,71q0,42,-29,71t-71,29Zm0,-440" +
                "q75,0,142.5,24T745,490q20,15,20.5,39.5T748,572q-17,17,-42,17.5T661,576q-38,-26,-84,-41t-97,-15" +
                "q-51,0,-97,15t-84,41q-20,14,-45,13t-42,-18q-17,-18,-17,-42.5t20,-39.5q55,-42,122.5,-65.5T480,400Z" +
                "m0,-240q125,0,235.5,41T914,317q20,17,21,42t-17,43q-17,17,-42,17.5T831,404q-72,-59,-161.5,-91.5" +
                "T480,280q-100,0,-189.5,32.5T129,404q-20,16,-45,15.5T42,402q-18,-18,-17,-43t21,-42q88,-75,198.5,-116" +
                "T480,160Z",
        )
    }

    val Bluetooth: ImageVector by lazy {
        symbol(
            "Bluetooth",
            "M440,823L440,576L284,732Q273,743 256,743Q239,743 228,732Q217,721 217,704Q217,687 228,676L424,480L228,284" +
                "Q217,273 217,256Q217,239 228,228Q239,217 256,217Q273,217 284,228L440,384L440,137Q440,119 452,107.5" +
                "Q464,96 480,96Q488,96 495,99Q502,102 508,108L680,280" +
                "Q686,286 688.5,293Q691,300 691,308Q691,316 688.5,323" +
                "Q686,330 680,336L536,480L680,624Q686,630 688.5,637Q691,644 691,652Q691,660 688.5,667Q686,674 680,680" +
                "L508,852Q502,858 495,861Q488,864 480,864Q464,864 452,852.5Q440,841 440,823ZM520,384L596,308L520,234" +
                "L520,384ZM520,726L596,652L520,576L520,726Z",
        )
    }

    val Usb: ImageVector by lazy {
        symbol(
            "Usb",
            "M480,880Q447,880 423.5,856.5Q400,833 400,800Q400,779 411,761Q422,743 440,732L440,640L320,640" +
                "Q287,640 263.5,616.5Q240,593 240,560L240,468Q222,459 211,441Q200,423 200,400Q200,367 223.5,343.5" +
                "Q247,320 280,320Q313,320 336.5,343.5Q360,367 360,400Q360,423 349,440Q338,457 320,468L320,560" +
                "Q320,560 320,560Q320,560 320,560L440,560L440,240L400,240Q388,240 382,229Q376,218 384,208L464,101" +
                "Q470,93 480,93Q490,93 496,101L576,208Q584,218 578,229Q572,240 560,240L520,240L520,560L640,560" +
                "Q640,560 640,560Q640,560 640,560L640,480L620,480" +
                "Q612,480 606,474Q600,468 600,460L600,340Q600,332 606,326" +
                "Q612,320 620,320L740,320Q748,320 754,326Q760,332 760,340" +
                "L760,460Q760,468 754,474Q748,480 740,480L720,480" +
                "L720,560Q720,593 696.5,616.5Q673,640 640,640L520,640L520,732Q539,742 549.5,760Q560,778 560,800" +
                "Q560,833 536.5,856.5Q513,880 480,880Z",
        )
    }

    val PlayArrow: ImageVector by lazy {
        symbol(
            "PlayArrow",
            "M320,687L320,273Q320,256 332,244.5Q344,233 360,233Q365,233 370.5,234.5Q376,236 381,239L707,446" +
                "Q716,452 720.5,461Q725,470 725,480Q725,490 720.5,499Q716,508 707,514L381,721Q376,724 370.5,725.5" +
                "Q365,727 360,727Q344,727 332,715.5Q320,704 320,687Z",
        )
    }

    /** MQTT, as meshtastic-android marks its MQTT settings and connection. */
    val Cloud: ImageVector by lazy {
        symbol(
            "Cloud",
            "M260,800Q169,800 104.5,737Q40,674 40,583Q40,505 87,444Q134,383 210,366Q235,274 310,217" +
                "Q385,160 480,160Q597,160 678.5,241.5Q760,323 760,440L760,440L760,440Q829,448 874.5,499.5" +
                "Q920,551 920,620Q920,695 867.5,747.5Q815,800 740,800L260,800ZM260,720L740,720Q782,720 811,691" +
                "Q840,662 840,620Q840,578 811,549Q782,520 740,520L680,520L680,440Q680,357 621.5,298.5Q563,240 480,240" +
                "Q397,240 338.5,298.5Q280,357 280,440L280,440L260,440Q202,440 161,481Q120,522 120,580Q120,638 161,679" +
                "Q202,720 260,720ZM480,480Q480,480 480,480Q480,480 480,480Q480,480 480,480Q480,480 480,480L480,480" +
                "L480,480Q480,480 480,480Q480,480 480,480Q480,480 480,480Q480,480 480,480L480,480L480,480" +
                "Q480,480 480,480Q480,480 480,480Q480,480 480,480Q480,480 480,480L480,480Z",
        )
    }

    fun of(kind: Transport): ImageVector = when (kind) {
        Transport.Network -> Wifi
        Transport.Bluetooth -> Bluetooth
        Transport.Serial -> Usb
        Transport.Mqtt -> Cloud
        Transport.Demo -> PlayArrow
    }
}
