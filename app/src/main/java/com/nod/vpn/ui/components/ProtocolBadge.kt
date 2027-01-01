package com.nod.vpn.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import com.nod.vpn.ui.theme.ProtoShadowsocks
import com.nod.vpn.ui.theme.ProtoTrojan
import com.nod.vpn.ui.theme.ProtoVless
import com.nod.vpn.ui.theme.ProtoVmess

@Composable
fun ProtocolBadge(
    protocol: Protocol,
    modifier: Modifier = Modifier
) {
    val accent = when (protocol) {
        Protocol.VLESS -> ProtoVless
        Protocol.VMESS -> ProtoVmess
        Protocol.TROJAN -> ProtoTrojan
        Protocol.SHADOWSOCKS -> ProtoShadowsocks
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = protocol.label.uppercase(),
            color = accent,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            letterSpacing = 0.6.sp,
            maxLines = 1
        )
    }
}
