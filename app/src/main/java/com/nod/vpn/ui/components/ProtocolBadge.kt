package com.nod.vpn.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import com.nod.vpn.ui.theme.ProtoShadowsocks
import com.nod.vpn.ui.theme.ProtoSocks
import com.nod.vpn.ui.theme.ProtoTrojan
import com.nod.vpn.ui.theme.ProtoUnsupported
import com.nod.vpn.ui.theme.ProtoVless
import com.nod.vpn.ui.theme.ProtoVmess
import com.nod.vpn.ui.theme.ProtoWarp

@Composable
fun ProtocolBadge(
    protocol: Protocol,
    modifier: Modifier = Modifier,
    unsupported: Boolean = false
) {
    val accent: Color = if (unsupported) {
        ProtoUnsupported
    } else {
        when (protocol) {
            Protocol.VLESS -> ProtoVless
            Protocol.VMESS -> ProtoVmess
            Protocol.TROJAN -> ProtoTrojan
            Protocol.SHADOWSOCKS -> ProtoShadowsocks
            Protocol.SOCKS5, Protocol.HTTP -> ProtoSocks
            Protocol.WIREGUARD -> ProtoWarp
            Protocol.HYSTERIA2 -> ProtoUnsupported
        }
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Text(
            text = protocol.label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.2.sp
            ),
            color = accent,
            maxLines = 1
        )
    }
}

@Composable
fun TagChip(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f))
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp
            ),
            color = accent,
            maxLines = 1
        )
    }
}
