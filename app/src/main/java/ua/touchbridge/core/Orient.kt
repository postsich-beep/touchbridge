package ua.touchbridge.core

/**
 * Поворот пульта по кнопке ⟳ (1.1.8): пульт сам не крутится, когда телефон наклоняют — например, лёжа.
 * Значения: "portrait", "landscape", "landscape_rev" и "auto" (по датчику, как раньше).
 */
object Orient {
    fun isLand(o: String) = o == "landscape" || o == "landscape_rev"

    /**
     * Куда повернуть по ⟳. Из горизонтали — в вертикаль. В горизонталь — той стороной, куда наклонён телефон
     * в момент нажатия (deg — как у OrientationEventListener: 90° — вверху левый край, 270° — правый,
     * -1 — неизвестно); телефон лежит плашмя или держат вертикально — той же стороной, что в прошлый раз.
     */
    fun next(nowLand: Boolean, deg: Int, lastSide: String): String {
        if (nowLand) return "portrait"
        return when (deg) {
            in 60..120 -> "landscape_rev"
            in 240..300 -> "landscape"
            else -> if (lastSide == "landscape_rev") "landscape_rev" else "landscape"
        }
    }
}
