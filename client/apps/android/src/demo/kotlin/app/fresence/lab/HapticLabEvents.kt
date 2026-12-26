package app.fresence.lab

import app.fresence.uikit.Haptic
import app.fresence.uikit.HapticPrimitive
import app.fresence.uikit.HapticPrimitive.CLICK
import app.fresence.uikit.HapticPrimitive.LOW_TICK
import app.fresence.uikit.HapticPrimitive.QUICK_FALL
import app.fresence.uikit.HapticPrimitive.QUICK_RISE
import app.fresence.uikit.HapticPrimitive.SLOW_RISE
import app.fresence.uikit.HapticPrimitive.SPIN
import app.fresence.uikit.HapticPrimitive.THUD
import app.fresence.uikit.HapticPrimitive.TICK
import app.fresence.uikit.HapticStep
import app.fresence.uikit.OplusEffect

// Android haptics guidance: at most three strengths are told apart (ratio 1.4+), a gap under 10 ms is not felt, 50 ms and more is.
internal const val SOFT = 0.5f
internal const val MEDIUM = 0.7f
internal const val STRONG = 1f
internal const val GAP = 50

/** Which vocabulary the phone has: Android primitives, or the OPPO and OnePlus effect catalog. */
internal enum class LabMotor { PIXEL, OPLUS }

internal class LabVariant(val title: String, val hint: String, val sound: LabSound)

private fun p(primitive: HapticPrimitive, scale: Float = STRONG, delayMs: Int = 0) = HapticStep(primitive, scale, delayMs)

private fun steps(title: String, hint: String, vararg steps: HapticStep) = LabVariant(title, hint, LabSound.Steps(steps.toList()))

private fun system(title: String, hint: String, effect: SystemEffect) = LabVariant(title, hint, LabSound.System(effect))

private fun oplus(title: String, hint: String, id: Int, strength: Strength = Strength.MEDIUM) = LabVariant(title, hint, LabSound.Vendor(id, strength))

/** The first variant of each list is the recommended one. */
internal enum class LabEvent(
    val title: String,
    val wanted: String,
    val now: Haptic,
    private val pixel: List<LabVariant>,
    private val oneplus: List<LabVariant>,
) {
    TICK_STEP(
        "Выбор пункта",
        "Короткий и легкий: идет на каждый пункт",
        Haptic.CHOICE_PICKED,
        listOf(
            steps("Легкий тик", "самый короткий", p(TICK, MEDIUM)),
            steps("Мягкий тик", "глуше и теплее", p(LOW_TICK)),
            system("Системный тик", "как в настройках Pixel", SystemEffect.TICK),
            steps("Тихий щелчок", "плотнее тика", p(CLICK, SOFT)),
        ),
        listOf(
            oplus("Самый слабый", "так OxygenOS отмечает вкладки и пункты", OplusEffect.WEAKEST),
            oplus("Слабый, тихо", "так щелкает системное колесо выбора", OplusEffect.WEAK, Strength.SOFT),
            system("Системный тик", "стандартный эффект Android", SystemEffect.TICK),
            oplus("Слабое зерно", "мягче и шершавее", OplusEffect.WEAK_GRANULAR),
        ),
    ),
    SCRUB(
        "Шаг перемотки",
        "Еле заметный: идет десятки раз подряд и не должен жужжать",
        Haptic.SCRUB_STEP,
        listOf(
            steps("Мягкий тик тихо", "еле слышная зубчатка", p(LOW_TICK, SOFT)),
            steps("Легкий тик тихо", "суше", p(TICK, SOFT)),
            steps("Мягкий тик сильно", "заметная зубчатка", p(LOW_TICK)),
            system("Системный тик", "самый сильный из вариантов", SystemEffect.TICK),
        ),
        listOf(
            oplus("Шаг уровня", "так щелкает системный ползунок", 152, Strength.SOFT),
            oplus("Самый слабый, тихо", "почти незаметный", OplusEffect.WEAKEST, Strength.SOFT),
            oplus("Слабое зерно, тихо", "шершавая зубчатка", OplusEffect.WEAK_GRANULAR, Strength.SOFT),
            system("Системный тик", "стандартный эффект Android", SystemEffect.TICK),
        ),
    ),
    CLICKED(
        "Нажатие",
        "Четкий щелчок, как кнопка",
        Haptic.MENU_PICKED,
        listOf(
            system("Системный щелчок", "настроен под Pixel на заводе", SystemEffect.CLICK),
            steps("Щелчок средний", "чуть тише системного", p(CLICK, MEDIUM)),
            steps("Щелчок сильный", "резче", p(CLICK)),
            steps("Щелчок тихий", "деликатный", p(CLICK, SOFT)),
        ),
        listOf(
            oplus("Слабый щелчок", "так OxygenOS щелкает клавиатурой", OplusEffect.WEAK),
            oplus("Кнопка навигации", "как системные кнопки внизу", 368),
            oplus("Касание 3D", "плотнее и длиннее", OplusEffect.TOUCH),
            system("Системный щелчок", "стандартный эффект Android", SystemEffect.CLICK),
        ),
    ),
    CHARGE(
        "Пока держишь палец",
        "Нарастает и подсказывает: держи еще, сейчас откроется",
        Haptic.HOLD_CHARGING,
        listOf(
            steps("Два разгона", "второй сильнее, ровно до открытия", p(QUICK_RISE, SOFT), p(QUICK_RISE)),
            steps("Долгий разгон", "одна плавная волна, обрывается в конце", p(SLOW_RISE)),
            steps(
                "Лесенка",
                "четыре тика все сильнее",
                p(LOW_TICK, SOFT),
                p(LOW_TICK, MEDIUM, 60),
                p(LOW_TICK, STRONG, GAP),
                p(TICK, delayMs = 40),
            ),
            LabVariant("Плавная волна", "только на новых Pixel", LabSound.Envelope(sharpness = 0.2f, ms = 320, peak = STRONG)),
        ),
        listOf(
            oplus("Расхождение", "по длине ровно до открытия", OplusEffect.SPREAD_OUT),
            oplus("Долгий", "ровный гул", 70),
            oplus("Выдох", "плавный, обрывается на открытии", OplusEffect.BREATHE_SPREAD_OUT),
            oplus("Прикрепить", "короткий подъем", OplusEffect.ATTACH),
        ),
    ),
    HEAVY(
        "Открылось",
        "Самый весомый щелчок: меню открылось",
        Haptic.HOLD_DONE,
        listOf(
            system("Системный тяжелый", "настроен под Pixel на заводе", SystemEffect.HEAVY_CLICK),
            steps("Щелчок сильный", "четко и коротко", p(CLICK)),
            steps("Щелчок с хвостом", "щелчок и сразу мягкий тик", p(CLICK), p(LOW_TICK, delayMs = 10)),
            steps("Глухой удар", "длинный, 0.3 секунды", p(THUD, MEDIUM)),
        ),
        listOf(
            oplus("Слабый щелчок сильно", "так OxygenOS отвечает на долгое нажатие", OplusEffect.WEAK, Strength.STRONG),
            system("Системный тяжелый", "стандартный эффект Android", SystemEffect.HEAVY_CLICK),
            oplus("Сильное зерно", "плотный", OplusEffect.STRONG_GRANULAR, Strength.STRONG),
            oplus("Касание 3D сильно", "самый увесистый", OplusEffect.TOUCH, Strength.STRONG),
        ),
    ),
    ARMED(
        "Дотянул",
        "Заметно: отпустишь сейчас - сработает",
        Haptic.SWIPE_ARMED,
        listOf(
            steps("Щелчок средний", "уверенная защелка", p(CLICK, MEDIUM)),
            steps("Тик сильный", "легче", p(TICK)),
            system("Системный щелчок", "плотнее", SystemEffect.CLICK),
            steps("Разгон", "мягко нарастает", p(QUICK_RISE, SOFT)),
        ),
        listOf(
            oplus("Край уровня", "так ползунок говорит: уперся в конец", OplusEffect.LEVEL_END),
            oplus("Сильное зерно", "короткая защелка", OplusEffect.STRONG_GRANULAR),
            oplus("Слабый щелчок", "легче", OplusEffect.WEAK),
            oplus("Расхождение", "длиннее и мягче", OplusEffect.SPREAD_OUT),
        ),
    ),
    DISARMED(
        "Вернул назад",
        "Слабее, чем дотянул: отмена",
        Haptic.SWIPE_DISARMED,
        listOf(
            steps("Тик тихий", "едва заметно", p(TICK, SOFT)),
            steps("Мягкий тик", "глухо", p(LOW_TICK, MEDIUM)),
            steps("Спад", "затухает", p(QUICK_FALL, SOFT)),
        ),
        listOf(
            oplus("Самый слабый, тихо", "едва заметно", OplusEffect.WEAKEST, Strength.SOFT),
            oplus("Слабое зерно, тихо", "шершаво", OplusEffect.WEAK_GRANULAR, Strength.SOFT),
            system("Системный тик", "стандартный эффект Android", SystemEffect.TICK),
        ),
    ),
    ON(
        "Включил",
        "Чуть сильнее, чем выключил",
        Haptic.SWITCH_ON,
        listOf(
            steps("Щелчок средний", "один четкий", p(CLICK, MEDIUM)),
            steps("Тик и щелчок", "два касания вверх", p(TICK, SOFT), p(CLICK, MEDIUM, GAP)),
            steps("Разгон", "мягко нарастает", p(QUICK_RISE, SOFT)),
        ),
        listOf(
            oplus("Самый слабый", "так щелкают системные тумблеры", OplusEffect.WEAKEST),
            oplus("Слабый щелчок", "заметнее", OplusEffect.WEAK),
            oplus("Умеренный", "длиннее", 2),
            oplus("Касание 3D", "плотнее", OplusEffect.TOUCH),
        ),
    ),
    OFF(
        "Выключил",
        "Слабее, чем включил",
        Haptic.SWITCH_OFF,
        listOf(
            steps("Тик средний", "легкий", p(TICK, MEDIUM)),
            steps("Щелчок тихий", "плотнее", p(CLICK, SOFT)),
            steps("Спад", "затухает", p(QUICK_FALL, SOFT)),
        ),
        listOf(
            oplus("Самый слабый, тихо", "как тумблер, только тише", OplusEffect.WEAKEST, Strength.SOFT),
            oplus("Слабый щелчок, тихо", "заметнее", OplusEffect.WEAK, Strength.SOFT),
            oplus("Слабое зерно", "шершаво", OplusEffect.WEAK_GRANULAR),
        ),
    ),
    SENT(
        "Отправилось",
        "Радостное, не длинное",
        Haptic.SENT,
        listOf(
            steps("Тук-ТУК", "тихо, потом сильно", p(TICK, SOFT), p(CLICK, delayMs = GAP)),
            steps("Взлет", "разгон и щелчок", p(QUICK_RISE, SOFT), p(CLICK)),
            steps("Три ступеньки", "все сильнее", p(LOW_TICK), p(TICK, delayMs = GAP), p(CLICK, delayMs = GAP)),
            steps("Волчок", "одно вращение", p(SPIN, SOFT)),
        ),
        listOf(
            oplus("Подтверждение", "так OxygenOS говорит: принято", OplusEffect.WEAK, Strength.STRONG),
            oplus("Прикрепить", "мягкий подъем", OplusEffect.ATTACH),
            oplus("Рывок", "будто улетело", OplusEffect.JERK),
            oplus("Отпечаток принят", "длинный и торжественный", 156),
        ),
    ),
    FAILED(
        "Не получилось",
        "Не спутать с успехом: повторяющиеся удары",
        Haptic.SEND_FAILED,
        listOf(
            system("Системный двойной", "настроен под Pixel на заводе", SystemEffect.DOUBLE_CLICK),
            steps("Два щелчка", "с паузой", p(CLICK, MEDIUM), p(CLICK, MEDIUM, 100)),
            steps("Три затухающих", "все слабее", p(CLICK), p(CLICK, MEDIUM, GAP), p(CLICK, SOFT, GAP)),
            steps("Два глухих удара", "тяжело и долго", p(THUD), p(THUD, MEDIUM, GAP)),
        ),
        listOf(
            oplus("Тройной", "так OxygenOS говорит: ошибка", OplusEffect.TRIPLE),
            system("Системный двойной", "стандартный эффект Android", SystemEffect.DOUBLE_CLICK),
            oplus("Край громкости", "будто уперся в стену", 153),
        ),
    ),
    LAND(
        "Плитка встала",
        "Ощущение, что вещь легла на место",
        Haptic.DROPPED,
        listOf(
            steps("Щелчок с хвостом", "приземлилась и осела", p(CLICK), p(LOW_TICK, MEDIUM, 10)),
            steps("Глухой удар", "тяжелая", p(THUD, MEDIUM)),
            steps("Падение", "спад и щелчок в конце", p(QUICK_FALL, SOFT), p(CLICK, MEDIUM)),
            system("Системный тяжелый", "один плотный", SystemEffect.HEAVY_CLICK),
        ),
        listOf(
            oplus("Слабое зерно сильно", "так система ставит панель на место", OplusEffect.WEAK_GRANULAR, Strength.STRONG),
            oplus("Снайпер", "острый и короткий", OplusEffect.SNIPER),
            oplus("Прикрепить", "будто примагнитилась", OplusEffect.ATTACH),
            oplus("Сильное зерно", "плотный", OplusEffect.STRONG_GRANULAR),
        ),
    ),
    TORN(
        "Стикер оторвался",
        "Рывок: что-то отклеилось",
        Haptic.STICKER_TORN,
        listOf(
            steps("Треск и щелчок", "два тика и отрыв", p(TICK, SOFT), p(TICK, MEDIUM, 30), p(CLICK, delayMs = 30)),
            steps("Щелчок и спад", "отрыв и затухание", p(CLICK), p(QUICK_FALL, SOFT, 20)),
            steps("Волчок", "одно вращение", p(SPIN, SOFT)),
        ),
        listOf(
            oplus("Рывок", "резкое движение", OplusEffect.JERK),
            oplus("Сильное зерно", "короткий отрыв", OplusEffect.STRONG_GRANULAR),
            oplus("Скольжение по клавишам", "легкий шорох", 12),
            oplus("Умеренный", "мягче", 2),
        ),
    ),
    ;

    fun variants(motor: LabMotor): List<LabVariant> = when (motor) {
        LabMotor.PIXEL -> pixel
        LabMotor.OPLUS -> oneplus
    }

    fun presets(motor: LabMotor): List<LabSound> = listOf(LabSound.App) + variants(motor).map { it.sound } + LabSound.None
}

internal enum class LabTry { CHOICES, SCRUB, TAP, HOLD, SWIPE, SWITCH, SEND, DROP, PEEL }

/** One screen of the lab: a moment of the app, a live control for it and the events that control plays. */
internal enum class LabPage(val title: String, val moment: String, val control: LabTry, val events: List<LabEvent>) {
    CHOICES(
        "Выбор из вариантов",
        "Ведешь пальцем по меню, выбираешь вариант, обрезка клипа прилипла к краю.",
        LabTry.CHOICES,
        listOf(LabEvent.TICK_STEP),
    ),
    SCRUBBING("Перемотка и зум", "Тянешь ползунок перемотки, крутишь зум камеры, гладишь кота.", LabTry.SCRUB, listOf(LabEvent.SCRUB)),
    TAPPING("Простое нажатие", "Нажал на плитку, выбрал пункт меню, началась запись клипа.", LabTry.TAP, listOf(LabEvent.CLICKED)),
    HOLDING(
        "Долгое нажатие",
        "Держишь палец на карточке: вибрация копится полсекунды и открывается меню.",
        LabTry.HOLD,
        listOf(LabEvent.CHARGE, LabEvent.HEAVY),
    ),
    SWIPING(
        "Свайп для действия",
        "Тянешь свайпом до порога, чувствуешь защелку. Передумал и вернул - отмена.",
        LabTry.SWIPE,
        listOf(LabEvent.ARMED, LabEvent.DISARMED),
    ),
    SWITCHING("Переключатель", "Тумблеры в настройках, инкогнито, пауза клипа.", LabTry.SWITCH, listOf(LabEvent.ON, LabEvent.OFF)),
    SENDING("Отправка", "Фото или клип ушли, вход в комнату. Или не ушли.", LabTry.SEND, listOf(LabEvent.SENT, LabEvent.FAILED)),
    DROPPING("Плитка встала на место", "Перетащил плитку или стикер и отпустил.", LabTry.DROP, listOf(LabEvent.LAND)),
    PEELING("Отрыв стикера", "Тянешь стикер из стопки, пока он не оторвется.", LabTry.PEEL, listOf(LabEvent.TORN)),
}

internal val HapticPrimitive.title: String
    get() = when (this) {
        CLICK -> "Щелчок"
        TICK -> "Тик"
        LOW_TICK -> "Мягкий тик"
        THUD -> "Удар"
        SPIN -> "Волчок"
        QUICK_RISE -> "Разгон"
        SLOW_RISE -> "Долгий разгон"
        QUICK_FALL -> "Спад"
    }

internal val HapticPrimitive.feel: String
    get() = when (this) {
        CLICK -> "четкий и собранный, основной"
        TICK -> "самый короткий и легкий"
        LOW_TICK -> "глуше тика, для частых повторов"
        THUD -> "тяжелый, с отзвуком"
        SPIN -> "покачивание, будто крутится"
        QUICK_RISE -> "быстро нарастает"
        SLOW_RISE -> "долго нарастает"
        QUICK_FALL -> "быстро затухает"
    }
