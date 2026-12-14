package com.github.kr328.clash.service.store

import android.content.Context
import com.github.kr328.clash.common.store.Store
import com.github.kr328.clash.common.store.asStoreProvider
import com.github.kr328.clash.service.PreferenceProvider
import com.github.kr328.clash.service.model.AccessControlMode
import java.util.*

class ServiceStore(context: Context) {
    private val store = Store(
        PreferenceProvider
            .createSharedPreferencesFromContext(context)
            .asStoreProvider()
    )

    var activeProfile: UUID? by store.typedString(
        key = "active_profile",
        from = { if (it.isBlank()) null else UUID.fromString(it) },
        to = { it?.toString() ?: "" }
    )

    var bypassPrivateNetwork: Boolean by store.boolean(
        key = "bypass_private_network",
        defaultValue = true
    )

    var accessControlMode: AccessControlMode by store.enum(
        key = "access_control_mode",
        defaultValue = AccessControlMode.AcceptAll,
        values = AccessControlMode.values()
    )

    var accessControlPackages by store.stringSet(
        key = "access_control_packages",
        defaultValue = emptySet()
    )

    var dnsHijacking by store.boolean(
        key = "dns_hijacking",
        defaultValue = true
    )

    var systemProxy by store.boolean(
        key = "system_proxy",
        defaultValue = true
    )

    var allowBypass by store.boolean(
        key = "allow_bypass",
        defaultValue = true
    )

    var allowIpv6 by store.boolean(
        key = "allow_ipv6",
        defaultValue = false
    )

    var tunStackMode by store.string(
        key = "tun_stack_mode",
        defaultValue = "mips"
    )

    var dynamicNotification by store.boolean(
        key = "dynamic_notification",
        defaultValue = true
    )

    var russianBypassPackages by store.stringSet(
        key = "russian_bypass_packages",
        defaultValue = DEFAULT_RUSSIAN_BYPASS_PACKAGES
    )

    companion object {
        val DEFAULT_RUSSIAN_BYPASS_PACKAGES: Set<String> = linkedSetOf(
            // Банки и финансы
            "ru.sberbankmobile",
            "com.idamob.tinkoff.android",
            "ru.alfabank.mobile.android",
            "ru.vtb24.mobilebanking.android",
            "ru.gazprombank.android.mobilebank.app",
            "com.openbank",
            "ru.raiffeisennews",
            "ru.sovcomcard.halva.v1",
            "ru.yoo.money",
            "ru.nspk.mirpay",
            "ru.psbank.mobile",
            "ru.mkb.mobile",
            // Яндекс и сервисы
            "ru.yandex.searchplugin",
            "ru.yandex.taxi",
            "ru.yandex.yandexmaps",
            "ru.yandex.yandexnavi",
            "ru.yandex.music",
            "ru.yandex.disk",
            "ru.yandex.mail",
            "ru.kinopoisk",
            "ru.yandex.lavka",
            "ru.yandex.eda",
            "ru.yandex.bank",
            // Соцсети, Госуслуги, маркетплейсы и рестораны/доставка
            "com.vkontakte.android",
            "com.vk.vkvideo",
            "ru.ok.android",
            "ru.mail.mailapp",
            "ru.rutube.app",
            "ru.rostel",
            "ru.ozon.app.android",
            "com.wildberries.ru",
            "com.avito.android",
            "ru.burgerking",
            "ru.vkusnoitochka",
            "com.aprel.vkusnoitochka",
            "ru.rostics.app",
            "com.kfc.ru",
            "ru.kfc.android",
        )

        fun isRussianPresetApp(packageName: String, label: String = ""): Boolean {
            if (DEFAULT_RUSSIAN_BYPASS_PACKAGES.contains(packageName)) return true
            val p = packageName.lowercase()
            val l = label.lowercase()
            val pkgTokens = listOf("vkusno", "rostic", "kfc.ru", "ru.kfc", "burgerking")
            if (pkgTokens.any { p.contains(it) }) return true
            val labelTokens = listOf("вкусно — и точка", "вкусно - и точка", "вкусно и точка", "rostic", "ростикс", "бургер кинг")
            return labelTokens.any { l.contains(it) }
        }
    }
}