package app.fresence.lab

private const val SHORT_MS = 60
private const val MEDIUM_MS = 250

internal class CatalogEffect(val id: Int, val ms: Int, val title: String)

internal enum class CatalogGroup(val title: String, private val lengths: IntRange) {
    SHORT("Короткие, до $SHORT_MS мс", 0..SHORT_MS),
    MEDIUM("Средние, до $MEDIUM_MS мс", SHORT_MS + 1..MEDIUM_MS),
    LONG("Длинные", MEDIUM_MS + 1..Int.MAX_VALUE),
    ;

    val effects: List<CatalogEffect> get() = OplusCatalog.filter { it.ms in lengths }
}

internal fun catalogTitle(id: Int): String = OplusCatalog.firstOrNull { it.id == id }?.let { "$id ${it.title}" } ?: "$id"

private val OplusCatalog = listOf(
    CatalogEffect(288, 14, "кнопка со щелчком"),
    CatalogEffect(289, 14, "кнопка гладкая"),
    CatalogEffect(303, 26, "отпустил клавишу"),
    CatalogEffect(305, 26, "отпустил слабо"),
    CatalogEffect(12, 29, "скольжение по клавишам"),
    CatalogEffect(68, 30, "слабое зерно"),
    CatalogEffect(9, 30, "деление шкалы"),
    CatalogEffect(0, 35, "самый слабый"),
    CatalogEffect(302, 35, "нажал клавишу"),
    CatalogEffect(304, 35, "нажал слабо"),
    CatalogEffect(157, 36, "клавиатура слабо"),
    CatalogEffect(158, 36, "клавиатура средне"),
    CatalogEffect(159, 36, "клавиатура сильно"),
    CatalogEffect(11, 37, "клик клавиши"),
    CatalogEffect(1, 45, "слабый"),
    CatalogEffect(69, 45, "сильное зерно"),
    CatalogEffect(13, 50, "снайпер"),
    CatalogEffect(152, 66, "шаг уровня"),
    CatalogEffect(367, 80, "недавние приложения"),
    CatalogEffect(368, 80, "кнопка навигации"),
    CatalogEffect(49, 80, "касание 3D"),
    CatalogEffect(2, 110, "умеренный"),
    CatalogEffect(53, 110, "рывок"),
    CatalogEffect(154, 146, "край уровня"),
    CatalogEffect(167, 151, "ассистент"),
    CatalogEffect(406, 155, "экран блокировки"),
    CatalogEffect(409, 187, "скриншот"),
    CatalogEffect(73, 200, "прикрепить"),
    CatalogEffect(55, 210, "double kill"),
    CatalogEffect(54, 220, "first blood"),
    CatalogEffect(75, 230, "kill"),
    CatalogEffect(430, 260, "клавиша-ползунок"),
    CatalogEffect(407, 266, "отпечаток добавлен"),
    CatalogEffect(76, 290, "double kill 2"),
    CatalogEffect(153, 297, "край громкости"),
    CatalogEffect(308, 330, "боковой переключатель"),
    CatalogEffect(471, 350, "очистить историю"),
    CatalogEffect(472, 350, "закрыть все приложения"),
    CatalogEffect(50, 350, "расхождение"),
    CatalogEffect(70, 350, "долгий"),
    CatalogEffect(3, 480, "тройной"),
    CatalogEffect(74, 620, "выдох"),
    CatalogEffect(527, 650, "обведи и найди"),
    CatalogEffect(156, 709, "отпечаток принят"),
)
