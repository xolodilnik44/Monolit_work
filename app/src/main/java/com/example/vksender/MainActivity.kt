package com.example.vksender

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var vkWebView: WebView

    /**
     * Данные текущего (незавершённого) рейса храним прямо в памяти —
     * это надёжнее, чем постоянно перечитывать несколько отдельных
     * значений из SharedPreferences между разными обработчиками кнопок.
     * В SharedPreferences значения только дублируются (см. persistTripState),
     * чтобы восстановить рейс, если приложение свернули/перезапустили.
     */
    private data class TripState(
        val route: String,
        val initialFuel: Float,
        var circleCount: Int = 0,
        var passengerSum: Int = 0
    )

    private var currentTrip: TripState? = null

    companion object {
        private const val STATE_PREFS_NAME = "vksender_state"
        private const val KEY_ON_ROUTE = "on_route"
        private const val KEY_CURRENT_ROUTE = "current_route"
        private const val KEY_INITIAL_FUEL = "initial_fuel"
        private const val KEY_CIRCLE_COUNT = "circle_count"
        private const val KEY_PASSENGER_SUM = "passenger_sum"

        private const val TRIPS_PREFS_NAME = "vksender_trips"
        private const val KEY_TRIPS_JSON = "trips_json"
    }

    // Адрес мессенджера VK, который грузится внутри приложения.
    // Если VK поменяет интерфейс и авто-отправка перестанет работать,
    // в первую очередь проверяйте функцию buildInjectionScript() ниже.
    private val VK_MESSAGES_URL = "https://vk.com/im"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        setupWebView()
        setupResizeHandle()

        val naButtonsGrid = findViewById<View>(R.id.naButtonsGrid)
        val circleSection = findViewById<View>(R.id.circleSection)
        val tripCounters = findViewById<TextView>(R.id.tripCounters)
        val passengerCountValue = findViewById<TextView>(R.id.passengerCountValue)
        var passengerCount = 0

        fun renderPassengerCount() {
            passengerCountValue.text = passengerCount.toString()
        }

        fun renderTripCounters() {
            val circles = currentTrip?.circleCount ?: 0
            val passengers = currentTrip?.passengerSum ?: 0
            tripCounters.text = "Круги: $circles\nПасс.: $passengers"
        }

        fun resetPassengerCount() {
            passengerCount = 0
            renderPassengerCount()
        }

        // Восстанавливаем состояние "на маршруте / не на маршруте" после
        // сворачивания или перезапуска приложения системой
        val statePrefs = getSharedPreferences(STATE_PREFS_NAME, MODE_PRIVATE)
        val onRoute = statePrefs.getBoolean(KEY_ON_ROUTE, false)
        if (onRoute) {
            currentTrip = TripState(
                route = statePrefs.getString(KEY_CURRENT_ROUTE, "") ?: "",
                initialFuel = statePrefs.getFloat(KEY_INITIAL_FUEL, 0f),
                circleCount = statePrefs.getInt(KEY_CIRCLE_COUNT, 0),
                passengerSum = statePrefs.getInt(KEY_PASSENGER_SUM, 0)
            )
            naButtonsGrid.visibility = View.GONE
            circleSection.visibility = View.VISIBLE
        } else {
            currentTrip = null
            naButtonsGrid.visibility = View.VISIBLE
            circleSection.visibility = View.GONE
        }
        renderTripCounters()

        // Кнопки "/На N" — при нажатии скрывают сетку и показывают "/Круг"
        // Формат заступления на маршрут теперь включает упоминание бота
        val naButtonsToCommands = mapOf(
            R.id.btnNa6 to "@monolitovec_bot /На 6",
            R.id.btnNa104 to "@monolitovec_bot /На 104",
            R.id.btnNa123 to "@monolitovec_bot /На 123",
            R.id.btnNa529 to "@monolitovec_bot /На 529"
        )

        for ((buttonId, command) in naButtonsToCommands) {
            findViewById<Button>(buttonId).setOnClickListener {
                val routeNumber = command.substringAfterLast(" ")
                askForFuelAmount("Топливо перед выездом на маршрут $routeNumber") { fuelAmount ->
                    sendToVk(command)
                    naButtonsGrid.visibility = View.GONE
                    circleSection.visibility = View.VISIBLE
                    currentTrip = TripState(route = routeNumber, initialFuel = fuelAmount.toFloat())
                    resetPassengerCount()
                    renderTripCounters()
                    persistTripState(statePrefs, currentTrip)
                }
            }
        }

        findViewById<Button>(R.id.btnAktiv).setOnClickListener {
            sendToVk("/Актив")
        }

        // "/Уйти" — если был активен маршрут, сначала спрашивает топливо в конце
        // и сохраняет запись о рейсе, потом отправляет сообщение и возвращает экран
        findViewById<Button>(R.id.btnUiti).setOnClickListener {
            val trip = currentTrip
            if (trip != null) {
                askForFuelAmount("Топливо по окончании маршрута ${trip.route}") { finalFuel ->
                    val fuelUsed = trip.initialFuel - finalFuel.toFloat()
                    saveTripRecord(trip.route, fuelUsed, trip.circleCount, trip.passengerSum)

                    sendToVk("@monolitovec_bot /Уйти")
                    circleSection.visibility = View.GONE
                    naButtonsGrid.visibility = View.VISIBLE
                    resetPassengerCount()
                    currentTrip = null
                    renderTripCounters()
                    statePrefs.edit()
                        .putBoolean(KEY_ON_ROUTE, false)
                        .remove(KEY_CURRENT_ROUTE)
                        .remove(KEY_INITIAL_FUEL)
                        .remove(KEY_CIRCLE_COUNT)
                        .remove(KEY_PASSENGER_SUM)
                        .apply()
                }
            } else {
                sendToVk("@monolitovec_bot /Уйти")
                circleSection.visibility = View.GONE
                naButtonsGrid.visibility = View.VISIBLE
                resetPassengerCount()
                renderTripCounters()
            }
        }

        findViewById<Button>(R.id.btnPassengersMinus).setOnClickListener {
            if (passengerCount > 0) {
                passengerCount -= 1
                renderPassengerCount()
            }
        }

        findViewById<Button>(R.id.btnPassengersPlus).setOnClickListener {
            passengerCount += 1
            renderPassengerCount()
        }

        // "/Круг" берёт число с кнопок +/−, а не из ручного ввода.
        // Каждое нажатие увеличивает счётчик кругов и добавляет пассажиров к сумме за маршрут.
        findViewById<Button>(R.id.btnCircle).setOnClickListener {
            val passengers = passengerCount
            sendToVk("/Круг $passengers")
            resetPassengerCount()

            currentTrip?.let { trip ->
                trip.circleCount += 1
                trip.passengerSum += passengers
                persistTripState(statePrefs, trip)
                renderTripCounters()
            }
        }

        // Блок "#Гараж" — значение вводится вручную в поле
        val garageValueInput = findViewById<EditText>(R.id.garageValueInput)

        findViewById<Button>(R.id.btnGarageVzyal).setOnClickListener {
            val value = garageValueInput.text.toString().trim()
            if (value.isEmpty()) {
                Toast.makeText(this, "Введите значение", Toast.LENGTH_SHORT).show()
            } else {
                sendToVk("#Гараж Взял $value")
                // Поле НЕ очищается — значение остаётся для последующего "Вернул"
            }
        }

        findViewById<Button>(R.id.btnGarageVernul).setOnClickListener {
            val value = garageValueInput.text.toString().trim()
            if (value.isEmpty()) {
                Toast.makeText(this, "Введите значение", Toast.LENGTH_SHORT).show()
            } else {
                sendToVk("#Гараж Вернул $value")
                garageValueInput.setText("")
            }
        }

        // Переход на экран истории рейсов (дата, маршрут, потраченное топливо)
        findViewById<Button>(R.id.btnTripHistory).setOnClickListener {
            startActivity(android.content.Intent(this, TripHistoryActivity::class.java))
        }
    }

    /**
     * Дублирует данные текущего рейса в SharedPreferences — на случай,
     * если приложение свернут / процесс перезапустит система. Используется
     * только для восстановления при следующем запуске onCreate(); в рамках
     * одной "живой" сессии приложения источник истины — currentTrip в памяти.
     */
    private fun persistTripState(prefs: android.content.SharedPreferences, trip: TripState?) {
        if (trip == null) return
        prefs.edit()
            .putBoolean(KEY_ON_ROUTE, true)
            .putString(KEY_CURRENT_ROUTE, trip.route)
            .putFloat(KEY_INITIAL_FUEL, trip.initialFuel)
            .putInt(KEY_CIRCLE_COUNT, trip.circleCount)
            .putInt(KEY_PASSENGER_SUM, trip.passengerSum)
            .apply()
    }

    /**
     * Показывает диалог с полем ввода количества топлива и вызывает onEntered
     * с введённым значением (0, если поле оставили пустым или ввели не число).
     */
    private fun askForFuelAmount(title: String, onEntered: (Double) -> Unit) {
        val input = EditText(this)
        input.inputType = android.text.InputType.TYPE_CLASS_NUMBER or
            android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        input.hint = "Количество топлива (л)"

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("ОК") { dialog, _ ->
                val value = input.text.toString().trim().toDoubleOrNull() ?: 0.0
                dialog.dismiss()
                onEntered(value)
            }
            .show()
    }

    /**
     * Сохраняет запись о завершённом рейсе (дата, маршрут, потраченное топливо,
     * количество кругов и суммарное количество пассажиров за маршрут)
     * в отдельное хранилище, которое читает TripHistoryActivity.
     */
    private fun saveTripRecord(route: String, fuelUsed: Float, circleCount: Int, passengerSum: Int) {
        val tripsPrefs = getSharedPreferences(TRIPS_PREFS_NAME, MODE_PRIVATE)
        val existingJson = tripsPrefs.getString(KEY_TRIPS_JSON, "[]") ?: "[]"
        val array = org.json.JSONArray(existingJson)

        val dateFormat = java.text.SimpleDateFormat("dd-MM-yy", java.util.Locale.getDefault())
        val dateStr = dateFormat.format(java.util.Date())

        val record = JSONObject()
        record.put("date", dateStr)
        record.put("route", route)
        record.put("fuelUsed", fuelUsed.toDouble())
        record.put("circleCount", circleCount)
        record.put("passengerSum", passengerSum)
        array.put(record)

        tripsPrefs.edit().putString(KEY_TRIPS_JSON, array.toString()).apply()
    }

    /**
     * Позволяет менять пропорции экрана между окном VK и панелью кнопок,
     * перетаскивая ручку (resizeHandle) вверх/вниз пальцем.
     * Сумма весов vkWebView + buttonsScrollContainer всегда остаётся равной 1,
     * так что при увеличении одного второй уменьшается на столько же.
     */
    private fun setupResizeHandle() {
        val rootContainer = findViewById<LinearLayout>(R.id.rootContainer)
        val resizeHandle = findViewById<View>(R.id.resizeHandle)
        val buttonsScrollContainer = findViewById<ScrollView>(R.id.buttonsScrollContainer)

        val minWeight = 0.15f
        val maxWeight = 0.85f

        var startY = 0f
        var startWebWeight = 0f

        resizeHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    startWebWeight = (vkWebView.layoutParams as LinearLayout.LayoutParams).weight
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val availableHeight = (rootContainer.height - resizeHandle.height).toFloat()
                    if (availableHeight > 0) {
                        val deltaY = event.rawY - startY
                        val deltaWeight = deltaY / availableHeight
                        var newWebWeight = startWebWeight + deltaWeight
                        newWebWeight = newWebWeight.coerceIn(minWeight, maxWeight)
                        val newButtonsWeight = 1f - newWebWeight

                        val webParams = vkWebView.layoutParams as LinearLayout.LayoutParams
                        webParams.weight = newWebWeight
                        vkWebView.layoutParams = webParams

                        val buttonsParams = buttonsScrollContainer.layoutParams as LinearLayout.LayoutParams
                        buttonsParams.weight = newButtonsWeight
                        buttonsScrollContainer.layoutParams = buttonsParams
                    }
                    true
                }
                else -> false
            }
        }
    }

    /**
     * Настраивает встроенный WebView: включает JS, сохранение сессии (куки),
     * и открывает VK внутри самого приложения.
     * Логиниться в VK нужно один раз вручную — дальше сессия сохранится.
     */
    private fun setupWebView() {
        vkWebView = findViewById(R.id.vkWebView)

        // Включает удалённую отладку WebView через chrome://inspect на компьютере
        // (полезно, если понадобится посмотреть реальную разметку VK и поправить селекторы ниже)
        if (0 != (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(vkWebView, true)

        vkWebView.settings.javaScriptEnabled = true
        vkWebView.settings.domStorageEnabled = true
        vkWebView.settings.databaseEnabled = true

        // Открываем ссылки внутри этого же WebView, а не во внешнем браузере.
        // После каждой загрузки страницы ставим "защиту" от случайного вызова клавиатуры.
        vkWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                view?.evaluateJavascript(buildKeyboardGuardScript(), null)
            }
        }

        vkWebView.loadUrl(VK_MESSAGES_URL)
    }

    /**
     * Скрипт-"страж": блокирует появление системной клавиатуры при обычном
     * касании полей ввода/чата внутри VK (пользователь работает только
     * через кнопки приложения). Пока выполняется наша автоматическая
     * вставка+отправка (sendToVk), защита временно отключается через
     * флаг window.__vkSenderAutomated — иначе автоотправка тоже перестала бы работать.
     */
    private fun buildKeyboardGuardScript(): String {
        return """
            (function() {
                if (window.__vkSenderGuardInstalled) { return; }
                window.__vkSenderGuardInstalled = true;
                window.__vkSenderAutomated = false;

                // Защита от клавиатуры должна работать только внутри самого мессенджера
                // (vk.com/im) — на экране входа (логин/пароль) ввод должен работать как обычно.
                function isMessengerScreen() {
                    try {
                        return window.location.hostname.indexOf('vk.com') !== -1
                            && window.location.pathname.indexOf('/im') === 0;
                    } catch (e) {
                        return false;
                    }
                }

                function isEditable(el) {
                    if (!el) return false;
                    var tag = el.tagName;
                    return tag === 'INPUT' || tag === 'TEXTAREA' || el.isContentEditable;
                }

                document.addEventListener('touchstart', function(e) {
                    if (!isMessengerScreen()) { return; }
                    if (window.__vkSenderAutomated) { return; }
                    if (isEditable(e.target)) {
                        e.preventDefault();
                        if (isEditable(document.activeElement)) {
                            document.activeElement.blur();
                        }
                    }
                }, { capture: true, passive: false });

                document.addEventListener('mousedown', function(e) {
                    if (!isMessengerScreen()) { return; }
                    if (window.__vkSenderAutomated) { return; }
                    if (isEditable(e.target)) {
                        e.preventDefault();
                    }
                }, { capture: true });

                document.addEventListener('focusin', function(e) {
                    if (!isMessengerScreen()) { return; }
                    if (window.__vkSenderAutomated) { return; }
                    if (isEditable(e.target)) {
                        e.target.blur();
                    }
                }, { capture: true });
            })();
        """.trimIndent()
    }

    /**
     * Автоматически вставляет текст в поле ввода открытого в VK чата
     * и отправляет его (кликом по кнопке "Отправить" + эмуляцией Enter).
     *
     * ВНИМАНИЕ: поиск поля ввода и кнопки отправки идёт по нескольким
     * вариантам атрибутов и эвристикам, т.к. VK может менять разметку сайта.
     * Если авто-отправка перестанет работать после обновления VK — включите
     * отладку через chrome://inspect (см. setupWebView) на debug-сборке,
     * откройте vk.com/im, посмотрите реальные атрибуты кнопки отправки
     * и поправьте findSendButtonNear() / список селекторов ниже.
     */
    private fun sendToVk(message: String) {
        val script = buildInjectionScript(message)
        vkWebView.evaluateJavascript(script) { result ->
            val cleaned = result?.trim('"')
            when (cleaned) {
                "NO_INPUT_FOUND" -> Toast.makeText(
                    this,
                    "Не найдено поле ввода чата. Откройте нужный диалог в VK и попробуйте снова.",
                    Toast.LENGTH_LONG
                ).show()
                "SENT_VIA_ENTER_ONLY" -> Toast.makeText(
                    this,
                    "Текст вставлен, но кнопка отправки не найдена — проверьте, ушло ли сообщение.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun buildInjectionScript(message: String): String {
        // JSONObject.quote() безопасно экранирует текст для вставки в JS-строку
        val safeMessage = JSONObject.quote(message)
        return """
            (function() {
                window.__vkSenderAutomated = true;

                var text = $safeMessage;

                // Проверяет, что элемент реально виден на экране ПРЯМО СЕЙЧАС,
                // а не просто существует где-то в DOM (VK может держать в памяти
                // скрытые/невидимые остатки предыдущего открытого чата)
                function isTrulyVisible(target) {
                    var node = target;
                    while (node) {
                        if (node.getAttribute && node.getAttribute('aria-hidden') === 'true') { return false; }
                        var st = window.getComputedStyle(node);
                        if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) === 0) { return false; }
                        node = node.parentElement;
                    }
                    var rect = target.getBoundingClientRect();
                    if (rect.width <= 0 || rect.height <= 0) { return false; }
                    if (rect.bottom <= 0 || rect.top >= window.innerHeight) { return false; }
                    if (rect.right <= 0 || rect.left >= window.innerWidth) { return false; }

                    // Дополнительная проверка: элемент может формально считаться
                    // "видимым" по CSS, но при этом быть физически перекрыт другим
                    // экраном поверх него (например, списком чатов в VK). Проверяем,
                    // что элемент — реально самый верхний в своей точке экрана.
                    var cx = Math.min(Math.max(rect.left + rect.width / 2, 0), window.innerWidth - 1);
                    var cy = Math.min(Math.max(rect.top + rect.height / 2, 0), window.innerHeight - 1);
                    var topEl = document.elementFromPoint(cx, cy);
                    if (!topEl) { return false; }
                    if (topEl !== target && !target.contains(topEl) && !topEl.contains(target)) {
                        return false;
                    }

                    return true;
                }

                function isSearchBox(target) {
                    var hint = (
                        (target.getAttribute('placeholder') || '') + ' ' +
                        (target.getAttribute('aria-label') || '')
                    ).toLowerCase();
                    return hint.indexOf('поиск') !== -1 || hint.indexOf('search') !== -1;
                }

                var candidates = Array.prototype.slice.call(
                    document.querySelectorAll('[contenteditable="true"][role="textbox"], div[contenteditable="true"], textarea')
                ).filter(function(c) { return isTrulyVisible(c) && !isSearchBox(c); });

                var el = candidates.length > 0 ? candidates[candidates.length - 1] : null;
                if (!el) { window.__vkSenderAutomated = false; return 'NO_INPUT_FOUND'; }

                el.focus();

                if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                    var nativeSetter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')
                        || Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value');
                    if (nativeSetter && nativeSetter.set) {
                        nativeSetter.set.call(el, text);
                    } else {
                        el.value = text;
                    }
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                } else {
                    document.execCommand('selectAll', false, null);
                    document.execCommand('insertText', false, text);
                    try {
                        el.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
                    } catch (e) {
                        el.dispatchEvent(new Event('input', { bubbles: true }));
                    }
                }

                // Ищет кнопку отправки рядом с полем ввода СТРОГО по подписи/атрибутам —
                // без "угадывания последнего элемента", чтобы случайно не попасть
                // по кнопке микрофона/голосового сообщения или другой соседней иконке.
                // Некоторые кнопки VK имеют англоязычные aria-label вида
                // "Send voice message" — простая проверка на "send" ловила и их,
                // поэтому здесь отдельный явный список запрещённых слов.
                var blockedLabelWords = ['микроф', 'mic', 'голос', 'запис', 'voice', 'audio', 'record'];
                function isBlockedLabel(label) {
                    for (var k = 0; k < blockedLabelWords.length; k++) {
                        if (label.indexOf(blockedLabelWords[k]) !== -1) { return true; }
                    }
                    return false;
                }

                function findSendButtonNear(inputEl) {
                    var container = inputEl.closest('form') || inputEl.parentElement;
                    for (var i = 0; i < 5 && container; i++) {
                        var candidates = container.querySelectorAll('button, [role="button"]');
                        for (var j = 0; j < candidates.length; j++) {
                            var c = candidates[j];
                            if (!isTrulyVisible(c)) { continue; }
                            var label = (
                                (c.getAttribute('aria-label') || '') + ' ' +
                                (c.getAttribute('title') || '') + ' ' +
                                (c.getAttribute('data-testid') || '')
                            ).toLowerCase();
                            if (isBlockedLabel(label)) { continue; }
                            if (label.indexOf('отправ') !== -1 || label.indexOf('send') !== -1) {
                                return c;
                            }
                            var useEl = c.querySelector('use');
                            if (useEl) {
                                var href = (useEl.getAttribute('href') || useEl.getAttribute('xlink:href') || '').toLowerCase();
                                if (href.indexOf('send') !== -1 && href.indexOf('voice') === -1) {
                                    return c;
                                }
                            }
                        }
                        container = container.parentElement;
                    }
                    return null;
                }

                // Возвращает true, если поле ввода всё ещё непустое (сообщение не ушло)
                function inputStillHasText() {
                    if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                        return el.value.trim().length > 0;
                    }
                    return (el.innerText || el.textContent || '').trim().length > 0;
                }

                function firstVisible() {
                    for (var i = 0; i < arguments.length; i++) {
                        if (arguments[i] && isTrulyVisible(arguments[i])) { return arguments[i]; }
                    }
                    return null;
                }

                var sendButton = firstVisible(
                    document.querySelector('button[type="submit"]'),
                    document.querySelector('[aria-label="Отправить"]'),
                    document.querySelector('[aria-label="Send"]'),
                    document.querySelector('[data-testid="submit-btn"]')
                ) || findSendButtonNear(el);

                var clickedNow = false;
                if (sendButton) {
                    sendButton.click();
                    clickedNow = true;
                }

                // Повторная попытка чуть позже — только если сообщение ещё НЕ ушло
                // (иначе к этому моменту поле уже пустое, и есть риск кликнуть не туда)
                setTimeout(function() {
                    if (inputStillHasText()) {
                        var retryButton = firstVisible(
                            document.querySelector('[aria-label="Отправить"]'),
                            document.querySelector('[aria-label="Send"]')
                        ) || findSendButtonNear(el);
                        if (retryButton) { retryButton.click(); }
                    }
                    // Возвращаем защиту от клавиатуры и убираем фокус с поля
                    el.blur();
                    window.__vkSenderAutomated = false;
                }, 400);

                function fireKey(type, keyName, code) {
                    var ev = new KeyboardEvent(type, {
                        key: keyName, code: code, keyCode: 13,
                        which: 13, bubbles: true
                    });
                    el.dispatchEvent(ev);
                }
                fireKey('keydown', 'Enter', 'Enter');
                fireKey('keypress', 'Enter', 'Enter');
                fireKey('keyup', 'Enter', 'Enter');

                return clickedNow ? 'OK' : 'SENT_VIA_ENTER_ONLY';
            })();
        """.trimIndent()
    }

    override fun onBackPressed() {
        if (::vkWebView.isInitialized && vkWebView.canGoBack()) {
            vkWebView.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
