# MIGA — Make Internet Great Again (`1.0-beta`)

[![GitHub Release](https://img.shields.io/github/v/release/painwhyvoid/miga?include_prereleases&label=%D0%A1%D0%BA%D0%B0%D1%87%D0%B0%D1%82%D1%8C%20APK&color=00F5D4&style=for-the-badge)](https://github.com/painwhyvoid/miga/releases)

> **[Скачать актуальный APK в разделе Releases](https://github.com/painwhyvoid/miga/releases)** • **[MIGA 1.0 beta (`v1.0-beta`)](https://github.com/painwhyvoid/miga/releases/tag/v1.0-beta)**  
> Прямые ссылки: [arm64-v8a (большинство смартфонов)](https://github.com/painwhyvoid/miga/releases/download/v1.0-beta/miga-1.0-beta-arm64-v8a.apk) • [armeabi-v7a](https://github.com/painwhyvoid/miga/releases/download/v1.0-beta/miga-1.0-beta-armeabi-v7a.apk) • [x86_64](https://github.com/painwhyvoid/miga/releases/download/v1.0-beta/miga-1.0-beta-x86_64.apk) • [universal](https://github.com/painwhyvoid/miga/releases/download/v1.0-beta/miga-1.0-beta-universal.apk)

Кастомный Android VPN-клиент (без root-прав, `com.miga.vpn`) на базе ядра **Mihomo (Clash.Meta)** с интерфейсом **Liquid Glass** (Material 3, тёмная тема), встроенным обходом DPI без VPN (**ByeByeDPI**), генератором **Cloudflare WARP** с обфускацией **AmneziaWG 3.1**, каскадированием **WARP → Proton VPN** и раздельным туннелированием для российских приложений.

> **Версия:** `1.0-beta` (`versionCode = 211038`)  
> **Минимальный Android:** Android 7.0+ (API 24, targetSdk 34)

---

## Возможности

- **Единый `VpnService` на базе Mihomo:** вся маршрутизация, DNS и туннелирование работают внутри одного системного `TunService` с локальным REST API контроллером (`127.0.0.1:9090`).
- **Auto-WARP (1 клик) через `warpscout`:**
  - Автоматическая регистрация аккаунта Cloudflare (через локальный SOCKS5-прокси `ByeByeDPI` при блокировке API со стороны провайдера).
  - Поиск быстрейшей ноды Cloudflare с выбором режима:
    - **Зарубежная (`без DME`)** — исключает московские узлы (`colo == "DME"`), подбирая ближайшие зарубежные дата-центры (`ARN`, `HEL`, `FRA`, `AMS` и др.).
    - **РФ-релей (`только DME`)** — отбирает московские узлы для работы в каскаде `WARP → Proton`.
  - Быстрый выбор порта Cloudflare (`2408`, `500`, `1701`, `4500`).
- **AmneziaWG 3.1 (`Amnezia31Patcher`) для WARP и Proton VPN:**
  - Режимы маскировки: **QUIC 3.1** (по умолчанию: `I1` Initial Long Header + случайные hex-пакеты `I2–I5`, `S1..S4 = 0`, `H1..H4 = 1..4`, `MTU = 1280`), **DNS 3.1**, **SIP 3.1**, **Классический NTC** и **Свой Hex-дамп**.
  - Экспорт готовых `.conf` файлов для совместимости с ПК и официальным клиентом AmneziaVPN.
- **Каскадное подключение `WARP → Proton`:**
  - Переключатель **«Каскад через WARP»** на карточке Proton VPN автоматически добавляет `dialer-proxy: "Auto-WARP"` и снижает `mtu` внутреннего туннеля до `1200` во избежание фрагментации пакетов.
- **Современные протоколы и подписки:**
  - Импорт ссылок `vless://` (Reality, xhttp/splithttp, ws, grpc, uTLS), `hy2://` / `hysteria2://`, `tuic://`, `ss://` (вкл. Shadowsocks-2022), `trojan://`.
  - Импорт подписок с отображением лимита трафика, даты истечения и автообновлением, плюс встроенный **HTTP GET-пинг** (`ProxyLatencyTester`) через прокси-туннель.
- **Динамическая маршрутизация (`roscomvpn-geosite` + `meta-rules-dat`):**
  - Автообновление `.mrs` баз каждые **12 часов** (`interval: 43200`) и кнопка принудительного обновления в настройках, с отказоустойчивым fallback на доменные правила при недоступности конкретного `.mrs`.
  - **17 категорий** с мгновенным переключением без разрыва VPN через `PUT /proxies/{group}`: `YouTube`, `Telegram`, `Discord`, `AI` (расширенный список доменов Google Gemini / Antigravity / NotebookLM, OpenAI / ChatGPT / LiveKit, Claude, Perplexity без блокировки UDP 443), `Meta`, `SoundCloud`, `TikTok`, `Twitch`, `Spotify`, `X (Twitter)`, `GitHub`, `GooglePlay`, `Speedtest`, `Games`, `World` и 2 пользовательских списка доменов (`byedpi.list`, `vpn-custom.list`).
  - Двухконтурный DNS (`respect-rules: true`, `fake-ip`): РФ-домены резолвятся через Яндекс DoT / `77.88.8.8`, зарубежные — через DoH (`1.1.1.1` / `dns.google`) поверх `ActiveVPN`.
- **Split Tunneling (без флага `TRANSPORT_VPN`):**
  - Исключение приложений через `VpnService.Builder.addDisallowedApplication`: встроенный РФ-пресет (Сбер, Т-Банк, Альфа, ВТБ, Газпромбанк, Райффайзен, МКБ, ПСБ, ЮMoney, Mir Pay, сервисы Яндекса, VK, VK Видео, ОК, Rutube, Госуслуги, Ozon, Wildberries, Авито, Burger King, Вкусно — и точка, Rostic's).
  - Кнопки **«Автовыбор РФ (1 клик)»** и **«Снять все»** в диалоге настройки.
- **Встроенный ByeByeDPI (`ciadpi`) без отдельного VPN:**
  - Работает как локальный SOCKS5-прокси (`127.0.0.1:1080`), автоматически запускается вместе с VPN и при генерации WARP.
  - Встроенный тестер стратегий обхода DPI, редактор доменов и экран опций в стиле Liquid Glass.
  - Автоматический сброс `UDP 443` (`REJECT`) применяется только для `YouTube`, когда тот направлен через `ByeByeDPI (без VPN)`.

---

## Схема работы

```mermaid
flowchart LR
    UI["MIGA UI (Liquid Glass)<br/>Главная • Маршрутизация • ByeByeDPI • Настройки"]
    API["REST API Mihomo<br/>127.0.0.1:9090"]
    TUN["ClashService / TunService<br/>(единый VpnService + addDisallowedApplication)"]
    CORE["Ядро Mihomo (libclash.so)<br/>WireGuard/AWG 3.1 • VLESS • HY2 • TUIC • SS"]
    WARP["warpscout.aar<br/>Регистрация WARP + скан нод (ARN / DME)"]
    DPI["ByeByeDPI (ciadpi)<br/>SOCKS5 127.0.0.1:1080"]
    INET(("Сеть / Интернет"))

    UI -->|"Переключение маршрутов (PUT /proxies)"| API
    UI -->|"Сборка config.yaml + commit"| TUN
    UI -->|"WARP (1 клик)"| WARP
    WARP -.->|"Регистрация при DPI через SOCKS5"| DPI
    TUN --> CORE
    API --> CORE
    CORE -->|"Auto-WARP / Proton (dialer-proxy) / VLESS / HY2"| INET
    CORE -->|"Категории на ByeByeDPI"| DPI --> INET
    CORE -->|"DIRECT"| INET
```

---

## Скриншоты UI

Скриншоты интерфейса размещаются в каталоге [`docs/screenshots/`](docs/screenshots/):

| Главная | Маршрутизация | ByeByeDPI | Настройки |
| :---: | :---: | :---: | :---: |
| *Поместите `docs/screenshots/home.png`* | *Поместите `docs/screenshots/routing.png`* | *Поместите `docs/screenshots/byedpi.png`* | *Поместите `docs/screenshots/settings.png`* |

> Для добавления скриншотов в репозиторий положите PNG/JPG-файлы в `docs/screenshots/` и замените заглушки на `![Главная](docs/screenshots/home.png)`.

---

## Скачать APK (`1.0-beta`)

Файлы релиза публикуются в разделе **Releases** и складываются при локальной сборке в `releases/1.0-beta/`:

| Файл | Архитектура | Назначение |
| --- | --- | --- |
| `miga-1.0-beta-arm64-v8a.apk` | `arm64-v8a` | Современные 64-битные Android-смартфоны (рекомендуется для большинства устройств) |
| `miga-1.0-beta-armeabi-v7a.apk` | `armeabi-v7a` | Старые 32-битные ARM-устройства |
| `miga-1.0-beta-x86_64.apk` | `x86_64` | Эмуляторы Android и x86_64-планшеты/хромбуки |
| `miga-1.0-beta-universal.apk` | `universal` | Универсальный APK со всеми ABI (крупнее по размеру, подходит для любого устройства) |

---

## Сборка из исходного кода

### Требования
- **JDK 17** (OpenJDK / Temurin 17)
- **Android SDK** (`platforms;android-34` / `35`, `build-tools;34.0.0`, `ndk;26.1.10909125`, `cmake;3.22.1`)
- **Go 1.22+** и **gomobile** (`go install golang.org/x/mobile/cmd/gomobile@latest && gomobile init`)

### 1. (Опционально) Пересборка `warpscout.aar`
Готовая библиотека уже лежит в `app/libs/warpscout.aar`. При изменении Go-кода в папке `../warpscout`:
```bash
cd ../warpscout
gomobile bind -target=android -androidapi 24 -o ../ClashMetaForAndroid/app/libs/warpscout.aar ./mobile
```

### 2. Сборка APK через Gradle
Укажите путь к Android SDK в `local.properties` (`sdk.dir=...`), затем выполните в корне проекта `ClashMetaForAndroid`:
```bash
# Release APK (все архитектуры + universal)
./gradlew assembleMetaRelease --no-daemon

# Или Debug APK
./gradlew assembleMetaDebug --no-daemon
```
Готовые файлы появятся в `app/build/outputs/apk/meta/release/` (`miga-1.0-beta-arm64-v8a.apk`, `miga-1.0-beta-armeabi-v7a.apk`, `miga-1.0-beta-x86_64.apk`, `miga-1.0-beta-universal.apk`).
Для подписи собственным ключом создайте `signing.properties` и `release.keystore` (оба файла исключены из git через `.gitignore`).

---

## Базовые open-source проекты
- [MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid) и ядро [MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)
- [vernette/warpscout](https://github.com/vernette/warpscout)
- [romanvht/ByeByeDPI](https://github.com/romanvht/ByeByeDPI)
- [hydraponique/roscomvpn-routing](https://github.com/hydraponique/roscomvpn-routing) / [roscomvpn-geosite](https://github.com/hydraponique/roscomvpn-geosite)
