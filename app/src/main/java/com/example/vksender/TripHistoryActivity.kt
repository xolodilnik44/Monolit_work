package com.example.vksender

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import java.util.Locale

/**
 * Показывает сохранённые рейсы: дата, номер маршрута, потраченное топливо,
 * количество кругов и суммарное количество пассажиров за маршрут.
 * Данные пишет MainActivity.saveTripRecord() при нажатии "/Уйти".
 * Позволяет полностью очистить историю (с подтверждением).
 */
class TripHistoryActivity : AppCompatActivity() {

    companion object {
        private const val TRIPS_PREFS_NAME = "vksender_trips"
        private const val KEY_TRIPS_JSON = "trips_json"
    }

    private lateinit var tripsContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trip_history)

        tripsContainer = findViewById(R.id.tripsContainer)

        findViewById<Button>(R.id.btnBack).setOnClickListener {
            finish()
        }

        findViewById<Button>(R.id.btnClearHistory).setOnClickListener {
            confirmAndClearHistory()
        }

        loadTrips()
    }

    /**
     * Читает сохранённые рейсы из SharedPreferences и перерисовывает список.
     * Вызывается при открытии экрана и после очистки истории.
     */
    private fun loadTrips() {
        tripsContainer.removeAllViews()

        val tripsPrefs = getSharedPreferences(TRIPS_PREFS_NAME, MODE_PRIVATE)
        val json = tripsPrefs.getString(KEY_TRIPS_JSON, "[]") ?: "[]"
        val array = JSONArray(json)

        if (array.length() == 0) {
            val emptyText = TextView(this)
            emptyText.text = "Пока нет сохранённых рейсов"
            emptyText.setTextColor(Color.WHITE)
            emptyText.setPadding(24, 32, 24, 32)
            tripsContainer.addView(emptyText)
            return
        }

        // Показываем последние рейсы сверху
        for (i in array.length() - 1 downTo 0) {
            val obj = array.getJSONObject(i)
            val date = obj.optString("date", "")
            val route = obj.optString("route", "")
            val fuelUsed = obj.optDouble("fuelUsed", 0.0)
            val circleCount = obj.optInt("circleCount", 0)
            val passengerSum = obj.optInt("passengerSum", 0)

            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(8, 12, 8, 12)

            row.addView(makeCell(date))
            row.addView(makeCell(route))
            row.addView(makeCell(formatFuel(fuelUsed)))
            row.addView(makeCell(circleCount.toString()))
            row.addView(makeCell(passengerSum.toString()))

            tripsContainer.addView(row)
            tripsContainer.addView(makeDivider())
        }
    }

    /**
     * Спрашивает подтверждение и, если пользователь согласен,
     * полностью удаляет всю сохранённую историю рейсов.
     */
    private fun confirmAndClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("Очистить историю")
            .setMessage("Удалить все сохранённые рейсы? Это действие нельзя отменить.")
            .setPositiveButton("Удалить") { dialog, _ ->
                val tripsPrefs = getSharedPreferences(TRIPS_PREFS_NAME, MODE_PRIVATE)
                tripsPrefs.edit().putString(KEY_TRIPS_JSON, "[]").apply()
                loadTrips()
                dialog.dismiss()
            }
            .setNegativeButton("Отмена") { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private fun makeCell(text: String): TextView {
        val cell = TextView(this)
        cell.text = text
        cell.textSize = 12f
        cell.setTextColor(Color.WHITE)
        cell.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        return cell
    }

    private fun makeDivider(): View {
        val divider = View(this)
        divider.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        divider.setBackgroundColor(Color.parseColor("#3A3A3A"))
        return divider
    }

    private fun formatFuel(value: Double): String {
        return if (value == value.toLong().toDouble()) {
            value.toLong().toString()
        } else {
            String.format(Locale.getDefault(), "%.1f", value)
        }
    }
}
