package com.vabugeode.app.ui.screens

import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class MapPointLinkTest {
    @Test fun distinguishesYandexPinsFromTheCentreInBothFormats() {
        for (link in listOf(
            "https://yandex.ru/maps/?pt=30.31,59.93,pm2rdm&z=15",
            "https://yandex.ru/maps/2/saint-petersburg/?ll=20.1%2C50.2&whatshere%5Bpoint%5D=30.31%2C59.93&whatshere%5Bzoom%5D=17&z=16",
            "https://yandex.com/maps/?whatshere[point]=30.31,59.93",
        )) assertEquals(link, 59.93 to 30.31, coordinatePair(link))
    }

    @Test fun acceptsOnlyTheExplicitLocationInOsmAndGoogle() {
        assertEquals(-10.0 to 180.0, coordinatePair(
            "https://www.openstreetmap.org/?mlon=180&mlat=-10#map=12/45.23/22.1"))
        assertEquals(-0.2 to 30.31, coordinatePair("https://maps.google.com/?q=-0.2%2C+30.31&z=15"))
        assertEquals(90.0 to -180.0, coordinatePair("https://www.google.com/maps/search/?api=1&query=90,-180"))
        assertEquals(0.0 to 1.0, coordinatePair("  HTTPS://GOOGLE.COM/maps?q=0,1   "))
    }

    @Test fun missingAmbiguousAndUnsupportedLinksNeverTurnIntoPoints() {
        val y = "https://yandex.ru/maps/?"
        val g = "https://www.google.com/maps/"
        val o = "https://openstreetmap.org/?"
        for (link in listOf(
            y+"ll=30,60", y+"pt=1,2~3,4", y+"pt=1,2&whatshere[point]=1,2", y+"pt=1,2&pt=3,4",
            y+"pt=3,4&%70t=4,3", y+"pt=181,20", y+"pt=60,91", y+"pt=1,2,3", y+"pt=1,2&rtext=1,2",
            y+"pt=1,2&source="+"x".repeat(2048), y+"pt=1,2%ZZ", y+"pt=NaN,35", y+"pt=1,2#other",
            g+"@60,30,18z", g+"?q=1,2&z=4&q=2,3", g+"search/?api=1&query=1,2&query_place_id=name",
            g+"?q=1e2,2", g+"?q=3,4,5", g+"?q=10%252C20", g+"?q=1,2%00", g+"?q=1,%0A2",
            o+"mlat=2#map=3/4/5", o+"mlat=5&mlon=6&mlon=8", o+"#map=12/40/30",
            "https://maps.app.goo.gl/example", "https://yandex.ru/map-widget/v1/?pt=15,60",
            "https://yandex.ru@unknown.invalid/maps/?pt=3,4", "https://unknown.invalid@yandex.ru/maps/?pt=1,2",
            "https://not-yandex.ru/maps/?pt=3,4", "https://yandex.ru:444/maps/?pt=3,4",
            "file:///maps/?pt=3,4", "https://yandex.ru/maps/?pt=1,2\nhttps://second.invalid",
        )) assertNull(link, coordinatePair(link))
    }

    @Test fun preservesSevenDecimalPlacesAndAxisOrderAcrossProviders() {
        val random = Random(31L)
        repeat(500) {
            val a = ((random.nextDouble() - 0.5) * 180).goalText()
            val b = ((random.nextDouble() - 0.5) * 360).goalText()
            val point = a.toDouble() to b.toDouble()
            assertEquals(point, coordinatePair("https://yandex.ru/maps/?pt=$b,$a"))
            assertEquals(point, coordinatePair("https://maps.google.com/?q=$a,$b"))
            assertEquals(point, coordinatePair("https://openstreetmap.org/?mlat=$a&mlon=$b"))
        }
    }
}
