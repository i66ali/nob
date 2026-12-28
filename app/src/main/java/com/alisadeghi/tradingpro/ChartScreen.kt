package com.alisadeghi.tradingpro

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** صفحه چارت: دریافت غیرهمزمان داده، اندیکاتور و اجرای معامله از روی سیگنال. */
@Composable
fun ChartScreen(symbol: SymbolInfo, onBack: () -> Unit) {
    val context = LocalContext.current
    var tf by remember { mutableStateOf("15m") }
    var candles by remember { mutableStateOf<List<MarketCandle>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<IndicatorResult?>(null) }
    var tapIdx by remember { mutableStateOf<Int?>(null) }
    var alertsOn by remember { mutableStateOf(Prefs.alertsEnabled) }
    var liveQuote by remember { mutableStateOf<MarketDataRepository.Quote?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var tradeSide by remember { mutableStateOf<String?>(null) }
    val s = Prefs.indicator

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        alertsOn = granted
        Prefs.alertsEnabled = granted
        if (granted) { SignalNotifications.ensureChannels(context); AlertService.start(context) }
    }

    LaunchedEffect(symbol.name, symbol.marketSymbol, tf, refreshKey) {
        error = ""
        candles = emptyList()
        result = null
        val loaded = runCatching { MarketDataRepository.ohlc(symbol, tf, 400) }
        loaded.onSuccess { data ->
            candles = data
            val closed = data.filter { candle -> !candle.isOpen }
            if (closed.isEmpty()) {
                result = null
                error = if (data.isEmpty()) "برای این نماد داده‌ای دریافت نشد." else "هنوز کندل بسته‌شده‌ای برای محاسبه سیگنال وجود ندارد."
            } else {
                val computed = runCatching { IndicatorEngine.compute(closed, s) }
                result = computed.getOrNull()
                if (computed.isFailure) error = "محاسبه اندیکاتور ناموفق بود: ${computed.exceptionOrNull()?.message ?: "خطای نامشخص"}"
            }
        }.onFailure { error = it.message ?: "خطا در دریافت اطلاعات بازار" }
    }

    // قیمت زنده همیشه در coroutine و خارج از رشته اصلی دریافت می‌شود.
    LaunchedEffect(symbol.name, symbol.marketSymbol) {
        while (true) {
            liveQuote = runCatching { MarketDataRepository.quote(symbol) }.getOrNull()
            delay(5000)
        }
    }

    Column(
        Modifier.fillMaxSize().padding(10.dp).verticalScroll(rememberScrollState())
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("‹ بازگشت", color = Blue, fontSize = 14.sp, modifier = Modifier.clickable { onBack() }.padding(4.dp))
            Spacer(Modifier.weight(1f))
            Text(symbol.name, color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        liveQuote?.let { live ->
            Text(
                "Bid " + Formats.price(live.bid, symbol.digits) + "  |  Ask " + Formats.price(live.ask, symbol.digits) +
                    "  |  Last " + Formats.price(live.last, symbol.digits),
                color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)
            )
        }

        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("1m", "5m", "15m", "30m", "1h", "4h", "1d").forEach { tfx ->
                Box(
                    Modifier.clickable { tf = tfx }
                        .background(if (tfx == tf) Green.copy(alpha = 0.2f) else Panel2, MaterialTheme.shapes.small)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) { Text(tfx, color = if (tfx == tf) Green else Muted, fontSize = 11.sp) }
            }
            Spacer(Modifier.weight(1f))
            Text("⟳", color = Muted, fontSize = 16.sp, modifier = Modifier.clickable { refreshKey++ }.padding(4.dp))
        }

        Box(Modifier.fillMaxWidth().height(340.dp).padding(top = 8.dp).background(Panel, MaterialTheme.shapes.small)) {
            if (candles.isEmpty()) {
                Text(if (error.isNotEmpty()) "خطا: $error" else "در حال دریافت…", color = Muted, modifier = Modifier.align(Alignment.Center))
            } else {
                PriceChart(
                    candles = candles, result = result, settings = s, digits = symbol.digits,
                    showLinReg = true, showZones = s.showZones, showSR = s.showSR,
                    showTrails = s.showTrailBuy || s.showTrailSell, showMarkers = true,
                    onTap = { tapIdx = it }
                )
            }
        }
        if (candles.isNotEmpty() && error.isNotBlank()) {
            Text(error, color = Red, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
        }

        val shown = tapIdx?.let { candles.getOrNull(it) } ?: candles.lastOrNull()
        if (shown != null) {
            val d = symbol.digits
            Text(
                "O " + Formats.price(shown.open, d) + "  H " + Formats.price(shown.high, d) +
                    "  L " + Formats.price(shown.low, d) + "  C " + Formats.price(shown.close, d),
                color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )
        }

        result?.let { res ->
            val isBuy = res.isBuyOnLastBar()
            val isSell = res.isSellOnLastBar()
            val suggestedSide = when {
                isBuy -> "buy"
                isSell -> "sell"
                res.position == 1 -> "buy"
                res.position == -1 -> "sell"
                else -> null
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    .clickable(enabled = suggestedSide != null) { suggestedSide?.let { tradeSide = it } }
            ) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val txt = when {
                                isBuy -> "▲ سیگنال BUY روی آخرین کندل بسته"
                                isSell -> "▼ سیگنال SELL روی آخرین کندل بسته"
                                res.position == 1 -> "وضعیت: LONG"
                                res.position == -1 -> "وضعیت: SHORT"
                                else -> "بدون پوزیشن"
                            }
                            Text(txt, fontSize = 12.sp, color = if (res.position == 1 || isBuy) Green else if (res.position == -1 || isSell) Red else Muted)
                            if (s.showDashboard) res.dashboard.split("\n").forEach { line ->
                                Text(line, color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("هشدار", color = Muted, fontSize = 10.sp)
                            Switch(checked = alertsOn, onCheckedChange = { enabled ->
                                if (enabled && android.os.Build.VERSION.SDK_INT >= 33 &&
                                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                else {
                                    alertsOn = enabled
                                    Prefs.alertsEnabled = enabled
                                    if (enabled) { SignalNotifications.ensureChannels(context); AlertService.start(context) }
                                    else AlertService.stop(context)
                                }
                            })
                        }
                    }
                    if (suggestedSide != null) {
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { tradeSide = suggestedSide },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Green)
                        ) { Text("معامله با این سیگنال · ${suggestedSide.uppercase()}", color = androidx.compose.ui.graphics.Color.Black) }
                    } else {
                        Text("با تشکیل سیگنال BUY یا SELL، امکان تنظیم معامله در این بخش فعال می‌شود.", color = Muted, fontSize = 10.sp)
                    }
                }
            }
        }
    }

    tradeSide?.let { side ->
        TradeSetupDialog(
            symbol = symbol,
            suggestedSide = side,
            referencePrice = liveQuote?.last ?: candles.lastOrNull()?.close ?: 0.0,
            onDismiss = { tradeSide = null }
        )
    }
}
