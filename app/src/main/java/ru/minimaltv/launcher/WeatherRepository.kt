package ru.minimaltv.launcher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

data class WeatherInfo(
    val city: String,
    val tempC: Int,
    val description: String,
    val source: String
)

object WeatherRepository {
    // Самара: координаты
    private const val SAMARA_LAT = 53.2001
    private const val SAMARA_LON = 50.15

    suspend fun fetchWeather(yandexKey: String): WeatherInfo? =
        withContext(Dispatchers.IO) {
            if (yandexKey.isNotBlank()) {
                fetchFromYandex(yandexKey)?.let { return@withContext it }
            }
            fetchFromOpenMeteo()
        }

    private fun fetchFromYandex(apiKey: String): WeatherInfo? {
        return try {
            val url = URL(
                "https://api.weather.yandex.ru/v2/forecast?lat=$SAMARA_LAT&lon=$SAMARA_LON&lang=ru_RU&limit=1"
            )
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("X-Yandex-Weather-Key", apiKey)
            }
            if (conn.responseCode != 200) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val fact = JSONObject(text).getJSONObject("fact")
            val temp = fact.getDouble("temp").roundToInt()
            val condition = fact.optString("condition", "")
            WeatherInfo("Самара", temp, yandexConditionToRu(condition), "Яндекс")
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromOpenMeteo(): WeatherInfo? {
        return try {
            val url = URL(
                "https://api.open-meteo.com/v1/forecast?latitude=$SAMARA_LAT&longitude=$SAMARA_LON" +
                    "&current_weather=true&timezone=Europe%2FSamara"
            )
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 7000
            }
            if (conn.responseCode != 200) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val current = JSONObject(text).getJSONObject("current_weather")
            val temp = current.getDouble("temperature").roundToInt()
            val code = current.getInt("weathercode")
            WeatherInfo("Самара", temp, weatherCodeToRu(code), "Open-Meteo")
        } catch (_: Exception) {
            null
        }
    }

    private fun yandexConditionToRu(code: String): String = when (code) {
        "clear" -> "ясно"
        "partly-cloudy" -> "малооблачно"
        "cloudy" -> "облачно с прояснениями"
        "overcast" -> "пасмурно"
        "light-rain" -> "небольшой дождь"
        "rain" -> "дождь"
        "heavy-rain" -> "сильный дождь"
        "showers" -> "ливень"
        "wet-snow" -> "дождь со снегом"
        "light-snow" -> "небольшой снег"
        "snow" -> "снег"
        "snow-showers" -> "снегопад"
        "hail" -> "град"
        "thunderstorm", "thunderstorm-with-rain", "thunderstorm-with-hail" -> "гроза"
        else -> ""
    }

    private fun weatherCodeToRu(code: Int): String = when (code) {
        0 -> "ясно"
        1, 2 -> "переменная облачность"
        3 -> "пасмурно"
        45, 48 -> "туман"
        51, 53, 55 -> "морось"
        61, 63, 65 -> "дождь"
        66, 67 -> "ледяной дождь"
        71, 73, 75, 77 -> "снег"
        80, 81, 82 -> "ливень"
        85, 86 -> "снегопад"
        95, 96, 99 -> "гроза"
        else -> ""
    }
}
