package com.example.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * قناة الإرسال المعتمدة لكل قالب رسالة.
 */
enum class MessageChannel(val arabicLabel: String) {
    SMS("رسالة نصية SMS"),
    IN_APP("إشعار داخل التطبيق"),
    EXTERNAL_SHARE("مشاركة محلية من هاتف المستخدم (Android Sharesheet)"),
    IN_APP_AND_SMS("إشعار داخل التطبيق + SMS"),
    IN_APP_AND_OPTIONAL_SMS("إشعار داخل التطبيق (وSMS عند الأهمية فقط)")
}

/**
 * المعرّفات الثابتة لجميع قوالب الرسائل الموحدة لتطبيق حساب العامل الذكي.
 */
enum class MessageTemplateId(
    val channel: MessageChannel,
    val titleArabic: String,
    val requiredVars: Set<String>,
    val optionalVars: Set<String> = emptySet(),
    val isSmsSensitive: Boolean = false
) {
    // التسجيل والتحقق
    OTP_ACTIVATION(
        channel = MessageChannel.SMS,
        titleArabic = "🔐 رمز تفعيل الحساب",
        requiredVars = setOf("OTP_CODE"),
        optionalVars = setOf("EXPIRY_MINUTES"),
        isSmsSensitive = true
    ),
    OTP_PASSWORD_RESET(
        channel = MessageChannel.SMS,
        titleArabic = "🔑 رمز استعادة كلمة المرور",
        requiredVars = setOf("OTP_CODE"),
        optionalVars = setOf("EXPIRY_MINUTES"),
        isSmsSensitive = true
    ),
    OTP_PHONE_VERIFICATION(
        channel = MessageChannel.SMS,
        titleArabic = "📲 رمز تأكيد رقم الهاتف",
        requiredVars = setOf("OTP_CODE"),
        optionalVars = setOf("EXPIRY_MINUTES"),
        isSmsSensitive = true
    ),
    WELCOME(
        channel = MessageChannel.IN_APP,
        titleArabic = "🎉 أهلاً بك في حساب العامل الذكي",
        requiredVars = emptySet(),
        optionalVars = setOf("USER_NAME")
    ),

    // الدعوات
    REFERRAL_INVITATION(
        channel = MessageChannel.EXTERNAL_SHARE,
        titleArabic = "🎁 دعوة لتجربة حساب العامل الذكي",
        requiredVars = setOf("REFERRAL_CODE"),
        optionalVars = setOf("APP_LINK")
    ),
    REFERRAL_REGISTERED(
        channel = MessageChannel.IN_APP,
        titleArabic = "👥 تسجيل مستخدم جديد عبر رمز دعوتك",
        requiredVars = setOf("INVITED_NAME"),
        optionalVars = setOf("REFERRAL_CODE", "DATE")
    ),
    REFERRAL_REWARD_PENDING(
        channel = MessageChannel.IN_APP,
        titleArabic = "⏳ طلب مكافأة الدعوة قيد المراجعة",
        requiredVars = setOf("REFERRAL_CODE"),
        optionalVars = setOf("DATE")
    ),
    REFERRAL_REWARD_GRANTED(
        channel = MessageChannel.IN_APP_AND_OPTIONAL_SMS,
        titleArabic = "🎁 تم اعتماد مكافأة الدعوة",
        requiredVars = setOf("REWARD_SUMMARY", "REASON"),
        optionalVars = setOf("BENEFICIARY_NAME", "REWARD_TYPE", "DURATION_LABEL", "EXPIRY_DATE", "DATE")
    ),
    REFERRAL_REWARD_REJECTED(
        channel = MessageChannel.IN_APP,
        titleArabic = "⚠️ تعذر اعتماد مكافأة الدعوة",
        requiredVars = setOf("REASON"),
        optionalVars = setOf("REFERRAL_CODE", "DATE")
    ),

    // المكافآت الإدارية (منفصلة عن مكافآت الإحالة)
    ADMIN_REWARD_DAYS(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "🎁 مكافأة إدارية: أيام اشتراك إضافية",
        requiredVars = setOf("DAYS", "REASON"),
        optionalVars = setOf("BENEFICIARY_NAME", "EXPIRY_DATE", "DATE")
    ),
    ADMIN_REWARD_PLAN(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "🏆 مكافأة إدارية: تفعيل باقة اشتراك",
        requiredVars = setOf("PLAN_NAME", "REASON"),
        optionalVars = setOf("BENEFICIARY_NAME", "DURATION_LABEL", "EXPIRY_DATE", "DATE")
    ),
    ADMIN_REWARD_POINTS(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "⭐ مكافأة إدارية: إضافة نقاط",
        requiredVars = setOf("POINTS", "REASON"),
        optionalVars = setOf("BENEFICIARY_NAME", "DATE")
    ),
    ADMIN_REWARD_CUSTOM(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "🎖️ مكافأة إدارية خاصة",
        requiredVars = setOf("REWARD_VALUE", "REASON"),
        optionalVars = setOf("BENEFICIARY_NAME", "DURATION_LABEL", "EXPIRY_DATE", "DATE")
    ),
    ADMIN_GRANT_NOTIFICATION(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "🎁 إشعار منحة إدارية معتمدة",
        requiredVars = setOf("REWARD_TYPE", "REWARD_VALUE", "REASON"),
        optionalVars = setOf("BENEFICIARY_NAME", "DURATION_LABEL", "EXPIRY_DATE", "DATE")
    ),

    // الاشتراكات
    SUBSCRIPTION_ACTIVATED(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "✅ تم تفعيل اشتراكك بنجاح",
        requiredVars = setOf("PLAN_NAME"),
        optionalVars = setOf("EXPIRY_DATE", "DATE")
    ),
    SUBSCRIPTION_EXPIRING_3_DAYS(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "⏰ تنبيه: اقتراب انتهاء الاشتراك",
        requiredVars = setOf("DAYS_LEFT", "EXPIRY_DATE"),
        optionalVars = setOf("PLAN_NAME")
    ),
    SUBSCRIPTION_EXPIRED(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "⚠️ انتهت صلاحية اشتراكك",
        requiredVars = setOf("EXPIRY_DATE"),
        optionalVars = setOf("PLAN_NAME")
    ),
    SUBSCRIPTION_RENEWED(
        channel = MessageChannel.IN_APP_AND_SMS,
        titleArabic = "🔄 تم تجديد اشتراكك بنجاح",
        requiredVars = setOf("PLAN_NAME", "EXPIRY_DATE"),
        optionalVars = setOf("DATE")
    ),
    PAYMENT_FAILED(
        channel = MessageChannel.IN_APP,
        titleArabic = "❌ تعذر إتمام عملية الدفع",
        requiredVars = setOf("REASON"),
        optionalVars = setOf("PLAN_NAME", "DATE")
    ),

    // الحساب والإدارة
    ADMIN_NOTIFICATION(
        channel = MessageChannel.IN_APP_AND_OPTIONAL_SMS,
        titleArabic = "📢 إشعار من إدارة حساب العامل الذكي",
        requiredVars = setOf("MESSAGE_BODY"),
        optionalVars = setOf("DATE")
    ),
    NEW_DEVICE_LOGIN(
        channel = MessageChannel.IN_APP_AND_OPTIONAL_SMS,
        titleArabic = "🛡️ تنبيه أمني: تسجيل دخول من جهاز جديد",
        requiredVars = setOf("DEVICE_NAME", "DATE"),
        optionalVars = setOf("LOCATION")
    ),
    ACCOUNT_UPDATED(
        channel = MessageChannel.IN_APP,
        titleArabic = "⚙️ تم تحديث بيانات حسابك",
        requiredVars = setOf("CHANGE_SUMMARY"),
        optionalVars = setOf("DATE")
    ),

    // المزامنة والنسخ الاحتياطي (إشعارات داخل التطبيق فقط)
    SYNC_SUCCESS(
        channel = MessageChannel.IN_APP,
        titleArabic = "☁️ تمت المزامنة بنجاح",
        requiredVars = setOf("OPERATIONS_COUNT"),
        optionalVars = setOf("DATE")
    ),
    SYNC_FAILED(
        channel = MessageChannel.IN_APP,
        titleArabic = "⚠️ تعذرت المزامنة مؤقتاً",
        requiredVars = setOf("REASON"),
        optionalVars = setOf("DATE")
    ),
    BACKUP_CREATED(
        channel = MessageChannel.IN_APP,
        titleArabic = "💾 تم إنشاء النسخة الاحتياطية بنجاح",
        requiredVars = setOf("WORKERS_COUNT", "FILE_SIZE"),
        optionalVars = setOf("DATE")
    ),
    BACKUP_RESTORED(
        channel = MessageChannel.IN_APP,
        titleArabic = "✅ تمت استعادة النسخة الاحتياطية بنجاح",
        requiredVars = setOf("WORKERS_COUNT", "OPERATIONS_COUNT"),
        optionalVars = setOf("DATE")
    ),
    BACKUP_RESTORE_FAILED(
        channel = MessageChannel.IN_APP,
        titleArabic = "❌ فشلت استعادة النسخة الاحتياطية",
        requiredVars = setOf("REASON"),
        optionalVars = setOf("DATE")
    ),
    DEVICE_LINKED(
        channel = MessageChannel.IN_APP,
        titleArabic = "🔗 تم ربط جهاز جديد بحسابك",
        requiredVars = setOf("DEVICE_NAME"),
        optionalVars = setOf("DATE")
    ),
    DEVICE_UNLINKED(
        channel = MessageChannel.IN_APP,
        titleArabic = "🔓 تم إلغاء ربط الجهاز من حسابك",
        requiredVars = setOf("DEVICE_NAME"),
        optionalVars = setOf("DATE")
    )
}

/**
 * رسالة مُصاغة وجاهزة للعرض أو الإرسال بعد اجتياز التحقق من جميع المتغيرات.
 */
data class RenderedMessage(
    val templateId: MessageTemplateId,
    val channel: MessageChannel,
    val title: String,
    val body: String,
    val previewHeader: String = "القناة: ${channel.arabicLabel} • المعرّف: ${templateId.name}"
)

/**
 * نتيجة صياغة قالب الرسالة — تمنع عرض أي placeholder غير مستبدل للمستخدم.
 */
sealed class MessageRenderResult {
    data class Success(val message: RenderedMessage) : MessageRenderResult()
    data class MissingVariables(
        val templateId: MessageTemplateId,
        val missingKeys: List<String>,
        val errorMessage: String
    ) : MessageRenderResult()
    data class ValidationError(
        val templateId: MessageTemplateId,
        val reason: String
    ) : MessageRenderResult()
}

/**
 * المستودع المركزي الموحد لجميع قوالب رسائل وإشعارات تطبيق حساب العامل الذكي.
 * - أسلوب رسمي واحترافي باللغة العربية.
 * - رموز تعبيرية منظمة حسب نوع الرسالة.
 * - توقيع موحد: إدارة حساب العامل الذكي.
 * - يمنع تمامًا عرض أي placeholder غير مستبدل مثل {CODE} أو {APP_LINK}.
 */
object MessageTemplateCatalog {
    const val SIGNATURE = "إدارة حساب العامل الذكي"
    const val APP_NAME = "حساب العامل الذكي"

    private val PLACEHOLDER_REGEX = Regex("""\{[A-Za-z0-9_]+\}""")
    private val URL_REGEX = Regex("""^https?://[^\s{}]+$""", RegexOption.IGNORE_CASE)
    private val OTP_SECRET_REGEX = Regex("""\b\d{4,8}\b""")
    private val BEARER_OR_JWT_REGEX = Regex("""(Bearer\s+[A-Za-z0-9._-]+|eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]*)""")

    fun channelHeader(templateId: MessageTemplateId): String =
        "القناة: ${templateId.channel.arabicLabel} • المعرّف: ${templateId.name}"

    fun formatDateArabic(epochMs: Long, includeTime: Boolean = false): String {
        if (epochMs <= 0L) return ""
        val pattern = if (includeTime) "yyyy/MM/dd HH:mm" else "yyyy/MM/dd"
        return SimpleDateFormat(pattern, Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }.format(Date(epochMs))
    }

    /**
     * يتحقق أن المستلم رقم هاتف صالح لإرسال SMS ويرفض البريد الإلكتروني نهائيًا.
     */
    fun validatePhoneForSms(rawPhone: String?): Boolean {
        val cleaned = rawPhone.orEmpty().trim()
        if (cleaned.isBlank()) return false
        if (cleaned.contains("@")) return false
        val lower = cleaned.lowercase(Locale.US)
        if (lower.endsWith(".app") || lower.endsWith(".local")) return false
        val digits = cleaned
            .replace(Regex("[٠-٩]")) { (it.value[0] - '٠').toString() }
            .replace(Regex("[۰-۹]")) { (it.value[0] - '۰').toString() }
            .filter(Char::isDigit)
        return digits.length in 7..15
    }

    /**
     * يتحقق من صلاحية رابط التحميل الرسمي قبل تضمينه في رسالة الدعوة.
     */
    fun isValidAppLink(rawUrl: String?): Boolean {
        val cleaned = rawUrl.orEmpty().trim()
        if (cleaned.isBlank()) return false
        if (PLACEHOLDER_REGEX.containsMatchIn(cleaned)) return false
        return URL_REGEX.matches(cleaned)
    }

    /**
     * ينقّح النصوص قبل كتابتها في السجلات لمنع تسريب رموز OTP أو التوكنات أو الأسرار.
     */
    fun sanitizeForLog(rawText: String, maskNumericCodes: Boolean = false): String {
        var result = rawText.replace(BEARER_OR_JWT_REGEX, "[REDACTED_TOKEN]")
        if (maskNumericCodes) {
            result = result.replace(OTP_SECRET_REGEX, "[REDACTED_CODE]")
        }
        return result.trim()
    }

    fun containsUnresolvedPlaceholder(text: String): Boolean =
        PLACEHOLDER_REGEX.containsMatchIn(text)

    /**
     * يصيغ القالب المطلوب ويتحقق من وجود جميع المتغيرات الإلزامية ومن خلو النص من placeholders.
     */
    fun render(
        templateId: MessageTemplateId,
        vars: Map<String, String> = emptyMap()
    ): MessageRenderResult {
        val cleanVars = vars.mapValues { (_, v) -> v.trim() }

        val missing = templateId.requiredVars.filter { key ->
            val value = cleanVars[key].orEmpty()
            value.isBlank() || PLACEHOLDER_REGEX.containsMatchIn(value)
        }.sorted()

        if (missing.isNotEmpty()) {
            return MessageRenderResult.MissingVariables(
                templateId = templateId,
                missingKeys = missing,
                errorMessage = "لا يمكن تجهيز الرسالة لعدم توفر المتغيرات المطلوبة: ${missing.joinToString("، ")}"
            )
        }

        // التحقق من عدم تمرير placeholders ضمن المتغيرات الاختيارية أيضًا
        cleanVars.forEach { (key, value) ->
            if (value.isNotBlank() && PLACEHOLDER_REGEX.containsMatchIn(value)) {
                return MessageRenderResult.ValidationError(
                    templateId = templateId,
                    reason = "قيمة المتغير ($key) غير صالحة لاحتوائها على رمز قالب غير مستبدل."
                )
            }
        }

        // تحقق إضافي خاص برابط التحميل في الدعوات: إما رابط صالح أو حذف السطر تمامًا
        val safeAppLink = if (templateId == MessageTemplateId.REFERRAL_INVITATION) {
            val rawLink = cleanVars["APP_LINK"].orEmpty()
            if (rawLink.isNotBlank() && !isValidAppLink(rawLink)) {
                return MessageRenderResult.ValidationError(
                    templateId = templateId,
                    reason = "رابط تحميل التطبيق الرسمي غير صالح."
                )
            }
            rawLink
        } else {
            cleanVars["APP_LINK"].orEmpty()
        }

        val body = buildTemplateBody(templateId, cleanVars, safeAppLink)
        val title = templateId.titleArabic

        if (containsUnresolvedPlaceholder(title) || containsUnresolvedPlaceholder(body)) {
            return MessageRenderResult.ValidationError(
                templateId = templateId,
                reason = "تم إيقاف عرض الرسالة لوجود متغير غير مستبدل داخل النص."
            )
        }

        return MessageRenderResult.Success(
            RenderedMessage(
                templateId = templateId,
                channel = templateId.channel,
                title = title,
                body = body,
                previewHeader = channelHeader(templateId)
            )
        )
    }

    private fun buildTemplateBody(
        templateId: MessageTemplateId,
        v: Map<String, String>,
        safeAppLink: String
    ): String = when (templateId) {
        MessageTemplateId.OTP_ACTIVATION -> signed(
            """
            🔐 مرحبًا بكم في تطبيق $APP_NAME.
            رمز تفعيل حسابك هو: ${v["OTP_CODE"]}
            ${optLine(v["EXPIRY_MINUTES"]) { "⏳ صالح لمدة $it دقائق." }}
            🛡️ يُرجى عدم مشاركة هذا الرمز مع أي شخص.
            """.trimIndent()
        )

        MessageTemplateId.OTP_PASSWORD_RESET -> signed(
            """
            🔑 تم طلب استعادة كلمة المرور لحسابك في تطبيق $APP_NAME.
            رمز التحقق الخاص بك هو: ${v["OTP_CODE"]}
            ${optLine(v["EXPIRY_MINUTES"]) { "⏳ صالح لمدة $it دقائق." }}
            🛡️ إذا لم تطلب ذلك، يُرجى تجاهل هذه الرسالة.
            """.trimIndent()
        )

        MessageTemplateId.OTP_PHONE_VERIFICATION -> signed(
            """
            📲 لتأكيد رقم هاتفك في تطبيق $APP_NAME، يُرجى استخدام الرمز التالي:
            رمز التأكيد: ${v["OTP_CODE"]}
            ${optLine(v["EXPIRY_MINUTES"]) { "⏳ صالح لمدة $it دقائق." }}
            🛡️ يُرجى عدم مشاركة هذا الرمز مع أي شخص.
            """.trimIndent()
        )

        MessageTemplateId.WELCOME -> signed(
            """
            🎉 مرحبًا ${v["USER_NAME"].orEmpty().ifBlank { "بك" }} في تطبيق $APP_NAME!
            يسعدنا انضمامك إلينا لإدارة حسابك ومستحقاتك ومتابعة أعمالك بكل سهولة ودقة.
            ✨ نتمنى لك تجربة موفقة ومنظمة.
            """.trimIndent()
        )

        MessageTemplateId.REFERRAL_INVITATION -> {
            val linkSection = if (safeAppLink.isNotBlank()) {
                "\n\n📲 رابط تحميل التطبيق:\n$safeAppLink"
            } else {
                ""
            }
            signed(
                "🎉 مرحبًا!\n\n" +
                    "أدعوك لتجربة تطبيق $APP_NAME لإدارة حسابك ومستحقاتك ومتابعة عملك بسهولة." +
                    linkSection +
                    "\n\n🎁 رمز دعوتي:\n${v["REFERRAL_CODE"]}\n\n" +
                    "استخدم رمز الدعوة عند التسجيل."
            )
        }

        MessageTemplateId.REFERRAL_REGISTERED -> signed(
            """
            👥 نحيطك علمًا بتسجيل مستخدم جديد عبر رمز دعوتك بنجاح.
            • الاسم: ${v["INVITED_NAME"]}
            ${optLine(v["REFERRAL_CODE"]) { "• رمز الدعوة: $it" }}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            ⏳ ستتم مراجعة الدعوة من الإدارة لاعتماد المكافأة المستحقة.
            """.trimIndent()
        )

        MessageTemplateId.REFERRAL_REWARD_PENDING -> signed(
            """
            ⏳ طلب مكافأة الدعوة الخاصة بالرمز (${v["REFERRAL_CODE"]}) مسجّل وقيد المراجعة من الإدارة.
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            📌 لا تُعد المكافأة ممنوحة حتى يتم اعتمادها رسميًا.
            """.trimIndent()
        )

        MessageTemplateId.REFERRAL_REWARD_GRANTED -> signed(
            """
            🎉 تهانينا! تم اعتماد ومنح مكافأة الدعوة في تطبيق $APP_NAME.
            ${optLine(v["BENEFICIARY_NAME"]) { "• المستفيد: $it" }}
            ${optLine(v["REWARD_TYPE"]) { "• نوع المكافأة: $it" }}
            • القيمة: ${v["REWARD_SUMMARY"]}
            ${optLine(v["DURATION_LABEL"]) { "• المدة: $it" }}
            • السبب: ${v["REASON"]}
            ${optLine(v["EXPIRY_DATE"]) { "📅 صالحة حتى: $it" }}
            ${optLine(v["DATE"]) { "🗓️ تاريخ المنح: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.REFERRAL_REWARD_REJECTED -> signed(
            """
            ⚠️ نحيطك علمًا بتعذر اعتماد مكافأة الدعوة${optInline(v["REFERRAL_CODE"]) { " للرمز ($it)" }}.
            • السبب: ${v["REASON"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.ADMIN_REWARD_DAYS -> signed(
            """
            🎁 تم منحك مكافأة إدارية معتمدة في تطبيق $APP_NAME.
            ${optLine(v["BENEFICIARY_NAME"]) { "• المستفيد: $it" }}
            • نوع المكافأة: أيام اشتراك إضافية
            • القيمة: ${v["DAYS"]} يوم
            • السبب: ${v["REASON"]}
            ${optLine(v["EXPIRY_DATE"]) { "📅 صالحة حتى: $it" }}
            ${optLine(v["DATE"]) { "🗓️ تاريخ المنح: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.ADMIN_REWARD_PLAN -> signed(
            """
            🏆 تم منحك مكافأة إدارية معتمدة في تطبيق $APP_NAME.
            ${optLine(v["BENEFICIARY_NAME"]) { "• المستفيد: $it" }}
            • نوع المكافأة: باقة اشتراك
            • الباقة: ${v["PLAN_NAME"]}
            ${optLine(v["DURATION_LABEL"]) { "• المدة: $it" }}
            • السبب: ${v["REASON"]}
            ${optLine(v["EXPIRY_DATE"]) { "📅 صالحة حتى: $it" }}
            ${optLine(v["DATE"]) { "🗓️ تاريخ المنح: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.ADMIN_REWARD_POINTS -> signed(
            """
            ⭐ تم منحك مكافأة إدارية معتمدة في تطبيق $APP_NAME.
            ${optLine(v["BENEFICIARY_NAME"]) { "• المستفيد: $it" }}
            • نوع المكافأة: نقاط
            • القيمة: ${v["POINTS"]} نقطة
            • السبب: ${v["REASON"]}
            ${optLine(v["DATE"]) { "🗓️ تاريخ المنح: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.ADMIN_REWARD_CUSTOM -> signed(
            """
            🎖️ تم منحك مكافأة إدارية خاصة معتمدة في تطبيق $APP_NAME.
            ${optLine(v["BENEFICIARY_NAME"]) { "• المستفيد: $it" }}
            • القيمة: ${v["REWARD_VALUE"]}
            ${optLine(v["DURATION_LABEL"]) { "• المدة: $it" }}
            • السبب: ${v["REASON"]}
            ${optLine(v["EXPIRY_DATE"]) { "📅 صالحة حتى: $it" }}
            ${optLine(v["DATE"]) { "🗓️ تاريخ المنح: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.ADMIN_GRANT_NOTIFICATION -> signed(
            """
            🎁 نحيطك علمًا باعتماد منحة إدارية جديدة في تطبيق $APP_NAME.
            ${optLine(v["BENEFICIARY_NAME"]) { "• المستفيد: $it" }}
            • النوع: ${v["REWARD_TYPE"]}
            • القيمة: ${v["REWARD_VALUE"]}
            ${optLine(v["DURATION_LABEL"]) { "• المدة: $it" }}
            • السبب: ${v["REASON"]}
            ${optLine(v["EXPIRY_DATE"]) { "📅 صالحة حتى: $it" }}
            ${optLine(v["DATE"]) { "🗓️ تاريخ المنح: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.SUBSCRIPTION_ACTIVATED -> signed(
            """
            ✅ تمت الموافقة على اشتراكك وتفعيله بنجاح في تطبيق $APP_NAME.
            • الباقة: ${v["PLAN_NAME"]}
            ${optLine(v["EXPIRY_DATE"]) { "📅 صالح حتى: $it" }}
            ${optLine(v["DATE"]) { "🗓️ تاريخ التفعيل: $it" }}
            ✨ جميع مزايا الحساب والمزامنة متاحة الآن.
            """.trimIndent()
        )

        MessageTemplateId.SUBSCRIPTION_EXPIRING_3_DAYS -> {
            val daysLabel = when (v["DAYS_LEFT"]) {
                "1" -> "يوم واحد"
                "2" -> "يومان"
                "3" -> "3 أيام"
                else -> "${v["DAYS_LEFT"]} أيام"
            }
            signed(
                """
                ⏰ تذكير مهم: يتبقى $daysLabel على انتهاء اشتراكك${optInline(v["PLAN_NAME"]) { " في باقة ($it)" }}.
                📅 تاريخ الانتهاء: ${v["EXPIRY_DATE"]}
                🔄 يُرجى تجديد الاشتراك لضمان استمرار المزايا دون انقطاع.
                """.trimIndent()
            )
        }

        MessageTemplateId.SUBSCRIPTION_EXPIRED -> signed(
            """
            ⚠️ نحيطك علمًا بانتهاء صلاحية اشتراكك${optInline(v["PLAN_NAME"]) { " في باقة ($it)" }}.
            📅 تاريخ الانتهاء: ${v["EXPIRY_DATE"]}
            🔄 يمكنك تجديد الاشتراك في أي وقت لاستعادة كامل المزايا.
            """.trimIndent()
        )

        MessageTemplateId.SUBSCRIPTION_RENEWED -> signed(
            """
            🔄 تم تجديد اشتراكك بنجاح في تطبيق $APP_NAME.
            • الباقة: ${v["PLAN_NAME"]}
            📅 صالح حتى: ${v["EXPIRY_DATE"]}
            ${optLine(v["DATE"]) { "🗓️ تاريخ التجديد: $it" }}
            ✨ شكرًا لاستمرار ثقتك بنا.
            """.trimIndent()
        )

        MessageTemplateId.PAYMENT_FAILED -> signed(
            """
            ❌ تعذر إتمام عملية الدفع${optInline(v["PLAN_NAME"]) { " لباقة ($it)" }}.
            • السبب: ${v["REASON"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            💡 يُرجى التحقق من بيانات التحويل أو المحاولة مجددًا.
            """.trimIndent()
        )

        MessageTemplateId.ADMIN_NOTIFICATION -> signed(
            """
            📢 ${v["MESSAGE_BODY"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.NEW_DEVICE_LOGIN -> signed(
            """
            🛡️ تنبيه أمني: تم تسجيل دخول إلى حسابك من جهاز جديد.
            • الجهاز: ${v["DEVICE_NAME"]}
            📅 الوقت: ${v["DATE"]}
            ${optLine(v["LOCATION"]) { "📍 الموقع التقريبي: $it" }}
            ⚠️ إذا لم تكن أنت، يُرجى تأمين حسابك فورًا.
            """.trimIndent()
        )

        MessageTemplateId.ACCOUNT_UPDATED -> signed(
            """
            ⚙️ تم تحديث بيانات حسابك في تطبيق $APP_NAME بنجاح.
            • التفاصيل: ${v["CHANGE_SUMMARY"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.SYNC_SUCCESS -> signed(
            """
            ☁️ تمت مزامنة بياناتك بنجاح (${v["OPERATIONS_COUNT"]} عملية).
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.SYNC_FAILED -> signed(
            """
            ⚠️ تعذرت المزامنة مؤقتًا، وتم حفظ بياناتك للمحاولة التلقائية لاحقًا.
            • السبب: ${v["REASON"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.BACKUP_CREATED -> signed(
            """
            💾 تم إنشاء النسخة الاحتياطية بنجاح.
            • عدد العمال: ${v["WORKERS_COUNT"]}
            • الحجم: ${v["FILE_SIZE"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.BACKUP_RESTORED -> signed(
            """
            ✅ تمت استعادة النسخة الاحتياطية بنجاح دون تكرار السجلات.
            • عدد العمال: ${v["WORKERS_COUNT"]}
            • عدد العمليات: ${v["OPERATIONS_COUNT"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.BACKUP_RESTORE_FAILED -> signed(
            """
            ❌ فشلت عملية استعادة النسخة الاحتياطية.
            • السبب: ${v["REASON"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.DEVICE_LINKED -> signed(
            """
            🔗 تم ربط الجهاز بنجاح بحسابك.
            • الجهاز: ${v["DEVICE_NAME"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )

        MessageTemplateId.DEVICE_UNLINKED -> signed(
            """
            🔓 تم إلغاء ربط الجهاز من حسابك.
            • الجهاز: ${v["DEVICE_NAME"]}
            ${optLine(v["DATE"]) { "📅 التاريخ: $it" }}
            """.trimIndent()
        )
    }

    private fun signed(content: String): String {
        val cleaned = content
            .lines()
            .filter { it.isNotBlank() || content.contains("\n\n") }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return "$cleaned\n\n$SIGNATURE"
    }

    private inline fun optLine(value: String?, formatter: (String) -> String): String =
        value?.takeIf { it.isNotBlank() }?.let(formatter).orEmpty()

    private inline fun optInline(value: String?, formatter: (String) -> String): String =
        value?.takeIf { it.isNotBlank() }?.let(formatter).orEmpty()

    /**
     * يُنتج معاينة كاملة لأي قالب مع توضيح القناة والمعرّف فوق الرسالة.
     */
    fun preview(
        templateId: MessageTemplateId,
        overrides: Map<String, String> = emptyMap()
    ): MessageRenderResult {
        val sampleDefaults = defaultSampleVariables(templateId)
        return render(templateId, sampleDefaults + overrides)
    }

    private fun defaultSampleVariables(templateId: MessageTemplateId): Map<String, String> = mapOf(
        "OTP_CODE" to "123456",
        "EXPIRY_MINUTES" to "5",
        "USER_NAME" to "أحمد محمد",
        "REFERRAL_CODE" to "SW-ABC123",
        "APP_LINK" to "",
        "INVITED_NAME" to "محمد علي",
        "BENEFICIARY_NAME" to "أحمد محمد",
        "REWARD_TYPE" to "أيام اشتراك",
        "REWARD_SUMMARY" to "15 يوم اشتراك مجاني",
        "REWARD_VALUE" to "ميزة تقارير إضافية",
        "DAYS" to "15",
        "PLAN_NAME" to "الباقة الاحترافية",
        "POINTS" to "100",
        "DURATION_LABEL" to "15 يومًا",
        "REASON" to "اعتماد إداري موثق",
        "DAYS_LEFT" to "3",
        "EXPIRY_DATE" to "2026/12/31",
        "DATE" to "2026/12/22",
        "MESSAGE_BODY" to "تذكير إداري مهم لمستخدمي التطبيق.",
        "DEVICE_NAME" to "Samsung Galaxy A54",
        "LOCATION" to "صنعاء",
        "CHANGE_SUMMARY" to "تحديث الاسم وبيانات التواصل",
        "OPERATIONS_COUNT" to "12",
        "WORKERS_COUNT" to "3",
        "FILE_SIZE" to "18 KB"
    ).filterKeys { it in templateId.requiredVars || it in templateId.optionalVars }
}
