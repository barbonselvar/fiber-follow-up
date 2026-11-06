package com.gamelingo.ai.translate

/**
 * Short menu/button labels are ambiguous without context ("Auto" → "cars", "Menu" → "food menu").
 * When a whole region is exactly one of these common game UI labels, use the game-UI meaning.
 */
object UiLabels {
    private val ar = mapOf(
        "auto" to "تلقائي", "menu" to "القائمة", "skip" to "تخطي", "back" to "رجوع", "hide" to "إخفاء",
        "show" to "إظهار", "save" to "حفظ", "load" to "تحميل", "q.save" to "حفظ سريع", "q.load" to "تحميل سريع",
        "quick save" to "حفظ سريع", "quick load" to "تحميل سريع", "settings" to "الإعدادات", "options" to "الخيارات",
        "config" to "الإعدادات", "preferences" to "التفضيلات", "log" to "السجل", "history" to "السجل",
        "backlog" to "سجل الحوار", "quit" to "خروج", "exit" to "خروج", "start" to "ابدأ", "new game" to "لعبة جديدة",
        "continue" to "متابعة", "resume" to "استئناف", "pause" to "إيقاف مؤقت", "ok" to "موافق", "yes" to "نعم",
        "no" to "لا", "cancel" to "إلغاء", "close" to "إغلاق", "next" to "التالي", "previous" to "السابق",
        "prev" to "السابق", "confirm" to "تأكيد", "retry" to "إعادة المحاولة", "main menu" to "القائمة الرئيسية",
        "title" to "الشاشة الرئيسية", "inventory" to "الحقيبة", "items" to "العناصر", "equip" to "تجهيز",
        "equipment" to "العتاد", "skills" to "المهارات", "status" to "الحالة", "map" to "الخريطة",
        "quest" to "المهمة", "quests" to "المهام", "shop" to "المتجر", "gallery" to "المعرض", "extras" to "إضافات",
        "credits" to "الشكر", "help" to "مساعدة", "about" to "حول", "volume" to "مستوى الصوت", "sound" to "الصوت",
        "music" to "الموسيقى", "voice" to "الصوت", "text speed" to "سرعة النص", "fullscreen" to "ملء الشاشة",
        "windowed" to "نافذة", "on" to "تشغيل", "off" to "إيقاف", "attack" to "هجوم", "defend" to "دفاع",
        "magic" to "سحر", "run" to "هروب", "flee" to "هروب", "level up" to "ارتقاء المستوى", "game over" to "انتهت اللعبة",
        "tap to continue" to "اضغط للمتابعة", "touch to start" to "المس للبدء", "tap to start" to "اضغط للبدء",
        "loading" to "جارٍ التحميل", "loading..." to "جارٍ التحميل…",
    )

    private val fr = mapOf(
        "auto" to "Auto", "menu" to "Menu", "skip" to "Passer", "back" to "Retour", "hide" to "Masquer",
        "save" to "Sauvegarder", "load" to "Charger", "settings" to "Paramètres", "options" to "Options",
        "log" to "Historique", "history" to "Historique", "quit" to "Quitter", "start" to "Commencer",
        "new game" to "Nouvelle partie", "continue" to "Continuer", "ok" to "OK", "cancel" to "Annuler",
        "close" to "Fermer", "next" to "Suivant",
    )

    fun lookup(text: String, target: String): String? {
        val key = text.lowercase().trim().trimEnd('!', ':').replace(Regex("\\s+"), " ")
        return when (target) {
            "ar" -> ar[key]
            "fr" -> fr[key]
            else -> null
        }
    }
}
