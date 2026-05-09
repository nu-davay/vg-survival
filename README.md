# VGSurvival

Серверный плагин для Paper 1.20.1, превращающий обычный survival в **event-driven сервер**: игроки голосуют за ивенты, побеждают, зарабатывают **осколки** (внутреннюю валюту) и попадают в топ. Ядро плагина — расширяемый движок ивентов с оркестратором, голосованием по порогу, расписанием по времени суток и MySQL-хранилищем статистики.

---

## Стек и сборка

- **Paper API** 1.20.1 (Java 17)
- **WorldGuard** 7.0.9 — обязательная зависимость (используется в Судном часе)
- **PlaceholderAPI** 2.11.5 — опционально (регистрирует expansion `vgs`)
- **CMI** — опционально (используется как канал для `broadcast`, иначе fallback на `Bukkit.broadcastMessage`)
- **MySQL 8.x** — обязательное хранилище (HikariCP + connector-j, оба relocate'нуты в `ru.vgsurvival.libs.*`)

```
./gradlew shadowJar
# → build/libs/vg-survival-1.0.0-SNAPSHOT.jar
```

Конфиг базы данных задаётся в `config.yml` (секция `database`). Подключение поднимается на `onEnable`; при ошибке плагин отключается.

---

## Цикл оркестратора

```
IDLE (голосование открыто) ──► PREPARING ──► RUNNING ──► COOLDOWN ──► IDLE …
```

- **IDLE** — голосование всегда открыто, пока есть хотя бы один **eligible** ивент (включён, не на кулдауне, хватает онлайна по `min-players`).
- Ивент стартует, как только за один из вариантов проголосовало **`ceil(online × threshold-percent)`** игроков (по умолчанию 50% онлайна).
- При каждом голосе доступные опции пересчитываются (`refreshVotingSession`), голоса сохраняются.
- Голоса игроков, вышедших с сервера, удаляются.
- **PREPARING** — обратный отсчёт перед стартом (по умолчанию 30 с) с анонсом.
- **RUNNING** — ивент идёт; раз в секунду вызывается `onTick`, обновляется BossBar, начисляются награды.
- **COOLDOWN** — пауза после ивента (по умолчанию 30 с), после которой голоса сбрасываются и цикл начинается заново.

Состояние оркестратора (`lastEventId`, кулдауны) сохраняется в MySQL и восстанавливается при рестарте.

---

## Ивенты

### 🩸 Судный час (`judgment-hour`)

PvP включается в выбранных WorldGuard-регионах. Игроки зарабатывают осколки за время в зоне и за убийства, теряют — за смерть.

- **Регионы** настраиваются командой `/vgevent regions add|remove|list` (хранятся в `judgment_regions.yml`). Если список пуст — действует на все регионы (не рекомендуется).
- **Награды (config-настраиваемые):**
  - `+per-minute-in-region` (по умолч. 1) — за каждую полную минуту нахождения в активном регионе
  - `+per-kill` (по умолч. 6) — за убийство игрока
  - `−on-death` (по умолч. 3) — снимается за каждую смерть, всегда
- **Anti-farm (KillTracker, hard-coded в коде):**
  - убийство одного и того же игрока подряд (стрик) — **0 осколков**
  - повтор < 5 мин — **0**
  - 5–15 мин — **50%**
  - > 15 мин или первое убийство — **100%**
- **BossBar** с обратным отсчётом и состоянием.
- **По умолчанию:** `prepare-seconds: 30`, `active-minutes: 60`, `cooldown-hours: 2`, `consecutive: false`, `min-players: 0`.

### 💜 Контроль Энда (`end-control`, FFA)

Игроки удерживают круговую зону в `world_the_end` (центр и радиус задаются в `config.yml`).

- **Зона:** круг по горизонтали (`zone.x`, `zone.z`, `zone.radius`), по периметру плагин расставляет блоки-маркеры (`ZoneBorderMarker`) и подсвечивает её частицами; в центре — голограмма-флаг с таймером, числом игроков в зоне и текущим лидером.
- **Очки за удержание:** раз в `score-interval-seconds` (по умолч. 30 с) каждому **активному** игроку в зоне начисляется `points-per-cycle / n` осколков (минимум 1). Чтобы начисление произошло, в зоне должно быть ≥ `min-zone-participants` (по умолч. 2) активных игроков.
- **Бонус за убийство в зоне:** `kill-bonus` (по умолч. 8) с множителями `streak-2-multiplier` (×1.5 при стрике ≥2) и `streak-3-multiplier` (×2.0 при стрике ≥3).
- **Anti-AFK:** `activity-timeout-seconds` — без движения / боя дольше этого времени → очки не идут.
- **Death cooldown:** `death-cooldown-seconds` — после смерти игрок не может зарабатывать в зоне указанное время.
- **Per-victim kill cooldown** (`KillCooldownTracker`) — защита от фарма одной жертвы.
- **BossBar** показывает таймер, число игроков в зоне и лидера.
- **По умолчанию:** `prepare-seconds: 30`, `active-minutes: 15`, `cooldown-hours: 1`, `consecutive: false`, `min-players: 3`.

### Финал ивента

После `onFinish` оркестратор:
1. Запускает `buildRewards()` — топ-3 игрокам выполняются команды из `top-rewards.{1,2,3}` (как консоль; `{player}` подставляется).
2. Сохраняет `EventRecord` в `event_history`.
3. Сохраняет per-player сессионную статистику (`player_session_stats`) и обновляет агрегаты (`player_event_stats`).
4. Печатает в чат итоговый лидерборд (топ-5).

---

## Осколки (валюта)

- Все начисления и списания идут через `ShardService` и попадают в таблицу транзакций `shard_ledger`.
- Команды:
  - `/event shards` — баланс + последние 10 транзакций
  - `/event top [n]` — топ игроков по балансу (≤ 20)
- Доступны через PlaceholderAPI.

---

## Команды

### Игровые: `/event`

| Команда | Действие |
|---|---|
| `/event vote` | Открыть GUI голосования (только в фазе IDLE; вне неё — сообщение о статусе) |
| `/event status` | Текущий статус: голосование / идущий ивент / cooldown |
| `/event stats [player]` | Статистика: баланс, всего участий, голосов, разбивка по ивентам (kills/deaths/points/best streak). Чужую видит только `vgsurvival.admin` |
| `/event top [n]` | Топ игроков по осколкам (по умолч. 10, максимум 20) |
| `/event shards` | Баланс + последние 10 транзакций по осколкам |

### Админские: `/vgevent` (permission `vgsurvival.admin`, default: op)

| Команда | Действие |
|---|---|
| `/vgevent status` | Фаза, текущий ивент, число голосов, последний ивент |
| `/vgevent list` | Все зарегистрированные ивенты со статусом (доступен / cooldown XXs / мало игроков) |
| `/vgevent start <id>` | Форс-старт ивента (минуя голосование) |
| `/vgevent stop` | Форс-стоп текущего ивента |
| `/vgevent vote start` | Принудительно открыть голосование |
| `/vgevent vote end` | Принудительно закрыть текущее голосование |
| `/vgevent cooldown clear <id>` | Сбросить кулдаун ивента |
| `/vgevent history [n]` | Последние N завершённых ивентов (default 5) |
| `/vgevent schedule list` | Все записи расписания |
| `/vgevent schedule add <id> <HH:mm>` | Добавить ежедневный авто-старт ивента |
| `/vgevent schedule remove <id> <HH:mm>` | Удалить запись расписания |
| `/vgevent schedule clear <id>` | Очистить всё расписание для ивента |
| `/vgevent regions list` | Список регионов Судного часа |
| `/vgevent regions add <regionId>` | Добавить WG-регион в Судный час |
| `/vgevent regions remove <regionId>` | Удалить WG-регион из Судного часа |
| `/vgevent reload` | Перезагрузить `config.yml` и переинициализировать ивенты (текущий ивент не прерывается) |

Все команды поддерживают tab-complete.

---

## Расписание (`/vgevent schedule`)

Сервис `ScheduleService` тикает раз в секунду и при наступлении точного `HH:mm` запускает указанный ивент через `adminForceStart` (если нет другого активного). Записи хранятся в MySQL-таблице `event_schedule` и кэшируются в памяти.

Если в момент срабатывания уже идёт другой ивент — авто-старт пропускается с записью в лог.

---

## PlaceholderAPI

Если PlaceholderAPI установлен, регистрируется expansion `vgs`:

| Плейсхолдер | Значение |
|---|---|
| `%vgs_shards%` | Баланс осколков игрока |
| `%vgs_event%` | Display-name текущего ивента (или `—`) |
| `%vgs_event_id%` | ID текущего ивента (или пусто) |
| `%vgs_event_timer%` | Оставшееся время `MM:SS` (или `—`) |
| `%vgs_event_phase%` | `IDLE` / `PREPARING` / `RUNNING` / `COOLDOWN` |

---

## Хранилище (MySQL)

Таблицы создаются автоматически:

| Таблица | Назначение |
|---|---|
| `event_history` | Завершённые ивенты (id, displayName, начало/конец, число участников, флаг force-stop) |
| `player_event_stats` | Агрегаты игрока (всего участий, голосов) |
| `player_session_stats` | Сессии игрока в конкретных ивентах (kills, deaths, points, best streak) |
| `shard_ledger` | Лог всех транзакций по осколкам |
| `orchestrator_state` | Key/value: `lastEventId`, активные кулдауны (для восстановления при рестарте) |
| `event_schedule` | Записи авто-старта `(eventId, HH:mm)` |

Конфиг пула — секция `database.pool` в `config.yml`.

---

## Конфиг (`config.yml`)

Главные параметры:

```yaml
events:
  voting:
    duration-seconds: 60                  # окно голосования (legacy, оставлено)
    options-count: 3                      # сколько опций показывать в GUI
    threshold-percent: 0.5                # доля онлайна для запуска
    cooldown-between-events-seconds: 30   # пауза между ивентами

  judgment-hour:
    enabled: true
    regions: ["warzone", "pvp_arena"]
    prepare-seconds: 30
    active-minutes: 60
    cooldown-hours: 2
    shards: { per-minute-in-region: 1, per-kill: 6, on-death: 3 }
    top-rewards: { 1: "", 2: "", 3: "" }  # консольные команды; {player} подставляется

  end-control:
    enabled: true
    zone: { world: world_the_end, x: 0.0, y: 64.0, z: 0.0, radius: 20.0 }
    min-zone-participants: 2
    points-per-cycle: 5
    score-interval-seconds: 30
    kill-bonus: 8
    streak-2-multiplier: 1.5
    streak-3-multiplier: 2.0
    activity-timeout-seconds: 30
    death-cooldown-seconds: 15
```

Всё сообщения (`messages.*`) поддерживают `&`-цвета.

---

## Как добавить новый ивент

1. Реализовать `ru.vgsurvival.api.event.GameEvent` (см. `EndControlEvent` как полный пример с тиками, BossBar, листенером, лидербордом и top-rewards).
2. Зарегистрировать в `VGSurvivalPlugin#registerGameEvents()`:
   ```java
   if (getConfig().getBoolean("events.my-event.enabled", true)) {
       eventRegistry.register(new MyEvent(this, shardService));
   }
   ```
3. Добавить секцию `events.my-event:` в `config.yml` с теми же общими полями (`enabled`, `display-name`, `description`, `icon`, `min-players`, `prepare-seconds`, `active-minutes`, `cooldown-hours`, `consecutive`, `messages.*`, `top-rewards.*`) и любыми специфичными для ивента.
4. Никаких правок ядра, GUI, оркестратора и сторэджа не нужно — всё подхватится автоматически.

---

## Пакетная структура

```
ru.vgsurvival
├── VGSurvivalPlugin             — bootstrap, lifecycle, регистрация ивентов и команд
├── api/
│   ├── event/                   — GameEvent, EventMeta, EventContext, EventState
│   ├── voting/                  — VoteOption, VotingState
│   ├── reward/                  — Reward, PlayerReward
│   └── storage/                 — DTO для записей в БД
├── core/
│   ├── orchestrator/            — EventOrchestrator, OrchestratorPhase (главный цикл)
│   ├── registry/                — EventRegistry (cooldown'ы, фильтрация)
│   ├── voting/                  — VotingSession (always-open, threshold-based)
│   ├── event/                   — EventStateMachine, EventRunner
│   ├── reward/                  — RewardService, CommandReward
│   ├── schedule/                — ScheduleService, ScheduleEntry (авто-старт по HH:mm)
│   └── storage/                 — StorageService (MySQL), OrchestratorSnapshot
├── events/
│   ├── judgment/                — JudgmentHourEvent + listener, регионы, KillTracker, RegionPresenceTracker
│   └── endcontrol/              — EndControlEvent + listener, ActivityTracker,
│                                  KillStreakTracker, KillCooldownTracker, ZoneDeathCooldown,
│                                  ZoneBorderMarker, FlagHologram
├── gui/                         — VotingMenu, GuiListener
├── command/                     — AdminCommand (/vgevent), PlayerCommand (/event)
├── shard/                       — ShardService, ShardRepository, ShardTransaction
├── papi/                        — VGSPapiExpansion
├── database/                    — DatabaseManager (Hikari)
└── util/                        — ColorUtil, TimeUtil
```

---

## Права

| Permission | По умолчанию | Описание |
|---|---|---|
| `vgsurvival.admin` | op | Доступ ко всем `/vgevent`, просмотр чужой статистики через `/event stats <player>` |

`/event` доступна всем игрокам.
