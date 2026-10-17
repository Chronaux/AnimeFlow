# AnimeFlow · Android 0.1.9

Нативный Android-клиент для поиска аниме и воспроизведения доступных HLS-потоков.

**Приоритет:** японское аудио (`ja`/`jpn`) и английские субтитры (`en`/`eng`).

## Что входит в исходники

- Каталог AniList: тренды, популярное, поиск, постеры, описание и рейтинги.
- KAA (`kaa.lt`) как основной источник: поиск совпадений, параллельная пагинация серий,
  получение HLS и независимых WebVTT субтитров.
- Дополнительные провайдеры через Anivexa (если доступны): AniNeko, AniZone, Reanime,
  AniBD, AniDBApp, MKissa. Только прямые HTTPS HLS; не поддерживаются iframe/DRM.
  Если источник возвращает только веб-плееры без прямой HLS-ссылки, приложение
  пробует KAA для того же аниме и эпизода (при достаточном совпадении).
- Автоматическая проверка доступности HLS-манифестов и сортировка серверов по
  измеренной на телефоне задержке с приоритетом английских soft-subs; ручная смена сервера
  через настройки плеера. При сбое воспроизведения плеер пытается переключиться
  на другой сервер; при неудаче показывает причину и кнопку повтора.
  Если дополнительный API недоступен, KAA продолжает работать.
- Media3 / ExoPlayer: собственный плеер для HLS, WebVTT-дорожки, автоматический приоритет JP/EN,
  возобновление просмотра, стандартные контролы.
- Локальное избранное и сохранение позиции просмотра через SharedPreferences.
- Material 3, тёмная тема, Android 9+ (API 28+).
- GitHub Actions workflow для тестов парсера и сборки **debug APK**.
- Проверка новых версий на запуске и вручную, загрузка APK из публичного `AnimeFlow-Updates`, контроль SHA-256, подтверждение установки через Android и очистка APK после успешного обновления.
- Отдельный ручной GitHub Actions workflow публикации **подписанных** обновлений в публичные Releases.

## Ограничения первой версии

1. Сборка и тесты проверяются GitHub Actions. Фактическое время открытия серий и выбор серверов нужно проверять на телефоне и сети пользователя.
2. **Интеграция с KAA основана на опубликованном исходном коде стороннего клиента**,
   а не на подтверждённом запуске этого приложения на телефоне. KAA вправе изменить
   API, видеохостинг, CORS/доступ, заголовки и структуру ответов.
3. Дополнительный Anivexa API является внешней экспериментальной зависимостью.
   Некоторые его провайдеры могут отвечать ошибкой или не предоставлять HLS.
   Обхода DRM, антибот-защиты и закрытого доступа в проекте нет.
4. Наличие Japanese Audio и English Soft Sub зависит от конкретного HLS. Если
   сервер не прислал субтитры, приложение их не создаёт.
5. Контролы выбора разрешения/аудиодорожек зависят от возможностей системного
   плеера и конкретного потока. Расширенный выбор дорожек планируется отдельно.
6. Приложение не скачивает контент, не хранит видео и не гарантирует права на его
   распространение. Используйте только законно доступные источники.

## Автообновления и подписанные релизы

См. **[docs/UPDATES.md](docs/UPDATES.md)** — одноразовая настройка постоянной подписи и GitHub Secrets, Windows PowerShell-скрипт `scripts/setup-update-secrets.ps1`, публикация новой подписанной версии в [AnimeFlow-Updates](https://github.com/Chronaux/AnimeFlow-Updates).

До настройки секретов в публичном репозитории **нет устанавливаемого обновления**. `latest.json` содержит версию 0. Для первоначального перехода со старых GitHub Actions debug APK на подписанный release APK, возможно, потребуется удалить старую установку (локальные данные будут удалены). После этого обновления должны устанавливаться поверх предыдущей версии, сохраняя данные.

## Сборка APK через GitHub (debug для разработки)

1. Откройте [Actions → Build Android APK](https://github.com/Chronaux/AnimeFlow/actions/workflows/build-apk.yml).
2. Откройте последний успешный запуск или нажмите **Run workflow** для ручной сборки.
3. Внизу страницы запуска скачайте артефакт **AnimeFlow-debug-apk** (для приватного репозитория требуется вход в GitHub).
4. Распакуйте ZIP с `app-debug.apk` и установите APK на Android.

Workflow запускается автоматически при каждом push в `main` и проверке pull request,
а также вручную. Сначала выполняется `:app:testDebugUnitTest`, затем сборка APK.
Workflow использует `gradle` из `gradle/actions/setup-gradle`, поэтому
`gradle-wrapper.jar` не нужен. Для локальной сборки можно использовать установленный
Gradle 8.13 и Android SDK 36: `gradle :app:assembleDebug`.

Если Android Studio предлагает синхронизировать проект через wrapper,
выполните один раз `gradle wrapper --gradle-version 8.13`, чтобы создать wrapper jar/scripts.

## Архитектура

```
app/src/main/java/dev/animeflow/
├── MainActivity.kt
├── data/
│   ├── Models.kt
│   ├── Http.kt
│   ├── AniListRepository.kt
│   ├── KaaPlayerParser.kt
│   ├── KaaSource.kt
│   └── WatchStore.kt
├── ui/
│   ├── AnimeFlowTheme.kt
│   └── App.kt
├── player/
│   └── PlayerPage.kt
└── update/
    ├── UpdateRepository.kt
    └── UpdatePromptHost.kt
```

Ключевые API:
- AniList GraphQL `https://graphql.anilist.co` (метаданные)
- KAA `POST https://kaa.lt/api/fsearch`
- KAA `GET https://kaa.lt/api/show/{slug}`
- KAA `GET https://kaa.lt/api/show/{slug}/episodes?ep={n}&lang=ja-JP`
- KAA `GET https://kaa.lt/api/show/{slug}/episode/{episodeSlug}`

Для использования любых источников соблюдайте применимые законы и условия сайтов.

## Основания для KAA-модуля
- https://github.com/aryaniiil/anime-api/blob/main/src/providers/kaa.py
- https://kunai.kitsunekode.in/docs/users/cli-reference
- https://github.com/KitsuneKode/kunai/tree/main/packages/providers/src/kickassanime
