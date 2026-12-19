package pl.angielski.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Prosty klient Gemini API (darmowy limit, własny klucz). Wywołuj poza wątkiem UI. */
object Gemini {

    class Turn(val role: String, val text: String) // role: "user" albo "model"

    fun ask(apiKey: String, model: String, system: String, turns: List<Turn>): JSONObject {
        val contents = JSONArray()
        for (t in turns) {
            contents.put(JSONObject()
                .put("role", t.role)
                .put("parts", JSONArray().put(JSONObject().put("text", t.text))))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject()
                .put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", JSONObject()
                .put("responseMimeType", "application/json")
                .put("temperature", 0.7))

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val c = url.openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 20000
        c.readTimeout = 60000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.setRequestProperty("x-goog-api-key", apiKey)
        c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val resp = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        c.disconnect()

        if (code !in 200..299) {
            val msg = try {
                JSONObject(resp).getJSONObject("error").optString("message", resp)
            } catch (e: Exception) { resp }
            throw RuntimeException("Błąd Gemini ($code): $msg")
        }

        val text = JSONObject(resp)
            .getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
            .getString("text")
        return parseJson(text)
    }

    private fun parseJson(text: String): JSONObject {
        val t = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = t.indexOf('{')
        val end = t.lastIndexOf('}')
        return JSONObject(if (start >= 0 && end > start) t.substring(start, end + 1) else t)
    }
}
