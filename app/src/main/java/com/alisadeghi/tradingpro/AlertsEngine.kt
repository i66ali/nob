package com.alisadeghi.tradingpro

import android.content.Context

/** موتور هشدار: بررسی سیگنال فقط بر اساس آخرین کندل بسته‌شده و منبع داده انتخابی. */
object AlertsEngine {

    suspend fun scanSymbol(context: Context, symbol: SymbolInfo, tf: String, settings: IndicatorSettings) {
        val candles = runCatching { MarketDataRepository.ohlc(symbol, tf, 200) }.getOrNull() ?: return
        val closed = candles.filter { !it.isOpen }
        if (closed.size < 30) return
        val res = IndicatorEngine.compute(closed, settings)
        val last = closed.last()
        if (res.isBuyOnLastBar()) {
            val confidence = IndicatorEngine.confidence(closed, settings, "BUY")
            if (confidence >= Prefs.minSignalConfidence) fire(context, symbol.name, tf, "BUY", last, symbol.digits, confidence)
        }
        if (res.isSellOnLastBar()) {
            val confidence = IndicatorEngine.confidence(closed, settings, "SELL")
            if (confidence >= Prefs.minSignalConfidence) fire(context, symbol.name, tf, "SELL", last, symbol.digits, confidence)
        }
    }

    private fun fire(context: Context, symbol: String, tf: String, side: String, candle: MarketCandle, digits: Int, confidence: Int) {
        if (!Prefs.alertsEnabled) return
        val key = "$symbol|$tf|${candle.time}|$side"
        if (!Prefs.claim(key)) return
        val d = if (digits > 0) digits else IndicatorEngine.guessDigits(candle.close)
        SignalNotifications.notifySignal(context, symbol, tf, side, candle.close, d, confidence)
        val tg = "▲ $side $symbol $tf @ " + Formats.price(candle.close, d) + " | اطمینان فنی: $confidence%"
        if (Prefs.telegramToken.isNotBlank() && Prefs.telegramChat.isNotBlank())
            SignalNotifications.sendTelegram(Prefs.telegramToken, Prefs.telegramChat, tg)
        Prefs.addHistory(context, "${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(candle.time))} | $symbol | $tf | $side | " + Formats.price(candle.close, d) + " | اطمینان فنی: $confidence%")
    }

    suspend fun scanWatchlist(context: Context, symbols: List<SymbolInfo>, tfs: List<String>, settings: IndicatorSettings) {
        symbols.filter { Prefs.isWatched(it.name) }.forEach { symbol ->
            tfs.forEach { tf -> runCatching { scanSymbol(context, symbol, tf, settings) } }
        }
    }
}
