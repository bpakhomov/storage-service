# Нагрузочное тестирование и сравнительный анализ `storage-service`

## 1. Описание стенда и методики

- **Стек:** Spring Boot, Hibernate, PostgreSQL 16 (`HikariCP`: `max-pool-size=10`, `minimum-idle=8`, `connection-timeout=3000ms`), Redis 7, балансировщик Nginx (`:8088`).
- **Сравниваемые реализации блокировок:**
  - ветка `main` — `pg_advisory_xact_lock` в PostgreSQL;
  - ветка `redislock` — распределённая блокировка `Redisson RLock` в Redis.
- **Сценарий A (общая нагрузка, `locustfile.py`):** 400 предварительно созданных и залогиненных пользователей (`user_1..user_400`, индивидуальные `storageName`), микс `POST /add`, `GET /page`, `GET /{storageName}/options`, `GET /{storageName}/options?version`, `PATCH /{storageName}/options?version`, замер на чистом плато после сброса статистики (`Reset Stats`).
- **Сценарий B (горячий ключ, `hot_locustfile.py`):** конкурентные мутации одного ключа `(hot_lock_user, hot-config)` (в изолированном и смешанном режимах).

---

## 2. Масштабирование нод (1 vs 2 vs 3 ноды, `1.0 CPU / 512M`)

| Конфигурация | Ветка | RPS (Aggregated) | Fails (%) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Max (ms) | CPU нод (%) | CPU Postgres (%) | Узкое место |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 нода × 1.0 CPU / 512M | `main` | 1559.97 | 493 / 182456 (0.27%) | 103.17 | 95 | 170 | 230 | 1425 | 95.25% | 73.20% | Перегрузка ноды (`95.25%` CPU, `88.90%` RAM, 4-сек всплеск `502 Bad Gateway`) |
| 2 ноды × 1.0 CPU / 512M | `main` | 1533.91 | 0 / 176996 (0%) | 101.67 | 94 | 150 | 200 | 366 | 51.89% / 51.87% | 75.86% | Упор в БД / объём `GET /page` (18 КБ) и паузы юзеров (`0` ошибок, нода разгружена до ~52% CPU) |
| 3 ноды × 1.0 CPU / 512M | `main` | 1534.83 | 0 / 176819 (0%) | 101.33 | 94 | 150 | 200 | 303 | 36.94% / 37.75% / 38.07% | 70.88% | Запас по CPU (~37% на ноду), упор в потолок 400 юзеров + БД/клиентский loop (`0` ошибок) |

---

## 3. Влияние характеристик машин (1 нода: `0.5 CPU` vs `1.0 CPU` vs `2.0 CPU`)

| Спеки ноды | Ветка | RPS (Aggregated) | Fails (%) | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Max (ms) | CPU ноды (%) | RAM ноды | Узкое место |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 нода × 0.5 CPU / 512M | `main` | 85.08 | 632 / 10023 (6.31%) | 3531.43 | 1600 | 18000 | 40000 | 60005 | 51.42% (лимит 0.5 CPU) | 434.4MiB / 512MiB (84.84%) | Жёсткий упор в `0.5 CPU` (в окне шли `register`/`login` с `BCrypt`, `500`/`504`/`401`) |
| 1 нода × 1.0 CPU / 512M | `main` | 1559.97 | 493 / 182456 (0.27%) | 103.17 | 95 | 170 | 230 | 1425 | 95.25% | 455.2MiB / 512MiB (88.90%) | CPU и память ноды |
| 1 нода × 2.0 CPU / 1G | `main` | 1612.21 | 0 / 191506 (0%) | 94.54 | 92 | 150 | 200 | 1286 | 86.62% (из 200%) | 584.6MiB / 1GiB (57.09%) | Хороший запас по CPU/RAM, упор в подачу 400 юзеров / Postgres (`66.27%`), `0` ошибок |

---

## 4. Сравнение блокировок: `pg_advisory_xact_lock` (`main`) vs `Redisson RLock` (`redislock`)

### 4.1 Обычная нагрузка (Сценарий A, 3 ноды × `1.0 CPU / 512M`)

| Метрика | `pg_advisory_xact_lock` (`main`) | `Redisson RLock` (`redislock`) |
| --- | --- | --- |
| Aggregated RPS | 1534.83 (Avg 101.33 ms, p50 94 ms, p95 150 ms, p99 200 ms, Max 303 ms) | 1454.68 (Avg 115.16 ms, p50 100 ms, p95 210 ms, p99 280 ms, Max 835 ms) |
| `POST /add` RPS / p50 / p95 | 353.90 / 120 ms / 170 ms | 335.38 / 120 ms / 230 ms |
| `PATCH` RPS / p50 / p95 | 118.92 / 110 ms / 160 ms | 113.93 / 120 ms / 220 ms |
| Fails (%) | 0 / 176819 (0%) | 0 / 171668 (0%) |
| CPU нод / Postgres / Redis | 36.94–38.07% / 70.88% / 6.59% | 42.17–48.61% / 68.63% / 8.23% |
| RAM / PIDS нод | 260.9–379.9 MiB / 64–67 | 364.0–466.0 MiB (до 91.01%) / 100–272 |

### 4.2 Чистый горячий ключ (Сценарий B1, 3 ноды × `1.0 CPU / 512M`)

| Метрика | `pg_advisory_xact_lock` (`main`) | `Redisson RLock` (`redislock`) |
| --- | --- | --- |
| `HOT POST /add` RPS / p50 / p95 | — | 203.27 / 28 ms / 550 ms (avg 122.22 ms, p99 970 ms, max 1957 ms) |
| `HOT PATCH` RPS / p50 / p95 | — | не запускался (только `HOT POST /add`) |
| Ошибки (`Failures`) | — | 0 / 12068 (0%) |
| Консистентность (`ACTUAL` / `min..max` version) | — | 1 `ACTUAL` (`13344`), 13343 `DEPRECATED` (`1..13343`), без пропусков |

### 4.3 Смешанная нагрузка: горячий ключ + обычные запросы (Сценарий B2, 60 `HotKeyLockUser` + 150 `ApiUser`)

| Метрика | `pg_advisory_xact_lock` (`main`) | `Redisson RLock` (`redislock`) |
| --- | --- | --- |
| `HOT` RPS / Fails | — | 173.97 / 0 (avg 313.06 ms, p50 33 ms, p95 1500 ms, p99 2700 ms, max 7566 ms) |
| `ApiUser` (`GET /page`, `GET /options`) p50 / p95 / Fails | — | 5–6 ms / 19–20 ms / 0 (всего 1061.76 RPS, avg 10.05 ms, p95 21 ms, 0 / 63707 fails) |
| CPU нод / Postgres / Redis | — | 41.69–43.15% / 68.92% / 11.48% |
| Консистентность в БД | — | 1 `ACTUAL` (`10841`), 10840 `DEPRECATED` (`1..10840`), без пропусков |

---

## Сырые данные прогонов

### Прогон №1 — `main`, 1 нода × `1.0 CPU / 512M` (Сценарий A)

**`docker stats --no-stream`:**
- `storage-service-1`: CPU `95.25%`, MEM `455.2MiB / 512MiB (88.90%)`, NET I/O `643MB / 677MB`, PIDS `225`
- `storage-service-2` (простой): CPU `0.05%`, MEM `309.1MiB / 512MiB (60.37%)`, PIDS `34`
- `storage-service-3` (простой): CPU `0.05%`, MEM `278.9MiB / 512MiB (54.47%)`, PIDS `34`
- `postgres`: CPU `73.20%`, MEM `78.34MiB / 14.43GiB (0.53%)`, NET I/O `309MB / 559MB`, PIDS `32`
- `redis`: CPU `3.49%`, MEM `11.95MiB / 14.43GiB (0.08%)`, PIDS `7`

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `/add` | 42053 | 120 | 115.01 | 17 | 1284 | 110 | 180 | 240 | 178.37 | 359.55 | 1.03 |
| GET | `/page` | 42042 | 103 | 99.27 | 7 | 1425 | 91 | 170 | 220 | 10184.14 | 359.45 | 0.88 |
| GET | `/{storageName}/options` | 42021 | 124 | 98.66 | 12 | 1411 | 90 | 160 | 220 | 109.80 | 359.27 | 1.06 |
| GET | `/{storageName}/options?version` | 42027 | 103 | 97.91 | 22 | 1323 | 90 | 160 | 220 | 104.47 | 359.32 | 0.88 |
| PATCH | `/{storageName}/options?version` | 14313 | 43 | 108.49 | 22 | 1232 | 100 | 180 | 230 | 189.25 | 122.37 | 0.37 |
| **ALL** | **Aggregated** | **182456** | **493** | **103.17** | **7** | **1425** | **95** | **170** | **230** | **2451.97** | **1559.97** | **4.22** |

**`Failures Statistics` (окно `14:32:41`–`14:32:45`, 4 сек):**
- `58` × `POST /add`: `CatchResponseError('Create failed: 502')`
- `62` × `POST /add`: `HTTPError('502 Server Error: Bad Gateway for url: /add')`
- `103` × `GET /page`: `HTTPError('502 Server Error: Bad Gateway for url: /page')`
- `124` × `GET /{storageName}/options`: `HTTPError('502 Server Error: Bad Gateway for url: /{storageName}/options')`
- `43` × `PATCH /{storageName}/options?version`: `HTTPError('502 Server Error: Bad Gateway for url: /{storageName}/options?version')`
- `103` × `GET /{storageName}/options?version`: `HTTPError('502 Server Error: Bad Gateway for url: /{storageName}/options?version')`

### Прогон №2 — `main`, 2 ноды × `1.0 CPU / 512M` (Сценарий A)

**`docker stats --no-stream`:**
- `storage-service-1`: CPU `51.89%`, MEM `447.1MiB / 512MiB (87.33%)`, NET I/O `1.44GB / 1.5GB`, PIDS `225`
- `storage-service-2`: CPU `51.87%`, MEM `339.7MiB / 512MiB (66.36%)`, NET I/O `304MB / 321MB`, PIDS `219`
- `storage-service-3` (простой): CPU `0.06%`, MEM `252.5MiB / 512MiB (49.32%)`, PIDS `34`
- `postgres`: CPU `75.86%`, MEM `84.16MiB / 14.43GiB (0.57%)`, NET I/O `573MB / 1.38GB`, PIDS `34`
- `redis`: CPU `3.62%`, MEM `7.891MiB / 14.43GiB (0.05%)`, PIDS `7`

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `/add` | 40804 | 0 | 119.47 | 52 | 363 | 120 | 160 | 220 | 179.50 | 353.62 | 0 |
| GET | `/page` | 40812 | 0 | 97.88 | 23 | 357 | 90 | 140 | 190 | 18030.36 | 353.69 | 0 |
| GET | `/{storageName}/options` | 40828 | 0 | 93.29 | 24 | 357 | 87 | 140 | 190 | 109.53 | 353.83 | 0 |
| GET | `/{storageName}/options?version` | 40829 | 0 | 93.41 | 28 | 355 | 87 | 140 | 190 | 104.58 | 353.84 | 0 |
| PATCH | `/{storageName}/options?version` | 13723 | 0 | 109.47 | 25 | 366 | 110 | 150 | 210 | 190.16 | 118.93 | 0 |
| **ALL** | **Aggregated** | **176996** | **0** | **101.67** | **23** | **366** | **94** | **150** | **200** | **4262.98** | **1533.91** | **0** |

### Прогон №3 — `main`, 3 ноды × `1.0 CPU / 512M` (Сценарий A)

**`docker stats --no-stream`:**
- `storage-service-1`: CPU `36.94%`, MEM `379.9MiB / 512MiB (74.21%)`, NET I/O `2.85GB / 2.98GB`, PIDS `65`
- `storage-service-2`: CPU `37.75%`, MEM `276.9MiB / 512MiB (54.08%)`, NET I/O `1.72GB / 1.8GB`, PIDS `67`
- `storage-service-3`: CPU `38.07%`, MEM `260.9MiB / 512MiB (50.96%)`, NET I/O `162MB / 171MB`, PIDS `64`
- `postgres`: CPU `70.88%`, MEM `128.5MiB / 14.43GiB (0.87%)`, NET I/O `1.14GB / 3.96GB`, PIDS `36`
- `redis`: CPU `6.59%`, MEM `9.18MiB / 14.43GiB (0.06%)`, NET I/O `211MB / 94.3MB`, PIDS `7`

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `/add` | 40771 | 0 | 119.70 | 40 | 303 | 120 | 170 | 230 | 178.41 | 353.90 | 0 |
| GET | `/page` | 40775 | 0 | 95.91 | 37 | 265 | 89 | 140 | 190 | 10019.09 | 353.94 | 0 |
| GET | `/{storageName}/options` | 40788 | 0 | 93.48 | 39 | 263 | 88 | 140 | 190 | 109.83 | 354.05 | 0 |
| GET | `/{storageName}/options?version` | 40785 | 0 | 93.43 | 38 | 264 | 88 | 140 | 190 | 104.46 | 354.02 | 0 |
| PATCH | `/{storageName}/options?version` | 13700 | 0 | 109.66 | 49 | 300 | 110 | 160 | 220 | 189.52 | 118.92 | 0 |
| **ALL** | **Aggregated** | **176819** | **0** | **101.33** | **37** | **303** | **94** | **150** | **200** | **2415.68** | **1534.83** | **0** |

### Прогон №4 — `main`, 1 нода × `0.5 CPU / 512M` (Сценарий A, в окне замера продолжались `register`/`login`)

**`docker stats --no-stream`:**
- `storage-service-1`: CPU `51.42%` (потолок квоты `0.5 CPU`), MEM `434.4MiB / 512MiB (84.84%)`, NET I/O `9.6MB / 10.9MB`, PIDS `227`
- `postgres`: CPU `10.66%`, MEM `53.3MiB / 14.43GiB (0.36%)`, NET I/O `5.17MB / 5.18MB`, PIDS `16`
- `redis`: CPU `1.03%`, MEM `9.473MiB / 14.43GiB (0.06%)`, PIDS `7`

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `/add` | 2353 | 175 | 3568.01 | 104 | 45275 | 1800 | 18000 | 35000 | 170.07 | 19.97 | 1.49 |
| POST | `/auth/login` | 134 | 66 | 30065.73 | 4501 | 60004 | 32000 | 55000 | 60000 | 121.27 | 1.14 | 0.56 |
| POST | `/auth/register` | 164 | 90 | 34176.07 | 12357 | 60005 | 37000 | 55000 | 59000 | 85.37 | 1.39 | 0.76 |
| GET | `/page` | 2246 | 123 | 2933.84 | 27 | 44486 | 1600 | 13000 | 36000 | 418.26 | 19.07 | 1.04 |
| GET | `/{storageName}/options` | 2167 | 82 | 2194.97 | 16 | 43512 | 1600 | 4400 | 20000 | 105.87 | 18.40 | 0.70 |
| GET | `/{storageName}/options?version` | 2095 | 56 | 1896.67 | 27 | 42756 | 1500 | 3600 | 17000 | 103.13 | 17.78 | 0.48 |
| PATCH | `/{storageName}/options?version` | 864 | 40 | 2369.01 | 117 | 36606 | 1600 | 4400 | 21000 | 174.78 | 7.33 | 0.34 |
| **ALL** | **Aggregated** | **10023** | **632** | **3531.43** | **16** | **60005** | **1600** | **18000** | **40000** | **196.18** | **85.08** | **5.36** |

**`Failures Statistics` (`11:26:01`–`11:27:59`):**
- `60` × `POST /add`: `HTTPError('500 Server Error: for url: /add')` (`11:26:07`–`11:27:59`)
- `115` × `POST /add`: `CatchResponseError('Create failed: 500')` (`11:26:05`–`11:27:57`)
- `34` × `POST /auth/login`: `CatchResponseError('Login failed: 401')` (`11:26:01`–`11:26:49`)
- `4` × `POST /auth/login`: `CatchResponseError('Login failed: 504')` (`11:26:12`–`11:26:31`)
- `28` × `POST /auth/login`: `CatchResponseError('Login failed: 500')` (`11:26:07`–`11:26:52`)
- `89` × `POST /auth/register`: `CatchResponseError('Register failed: 500')` (`11:26:07`–`11:26:49`)
- `1` × `POST /auth/register`: `CatchResponseError('Register failed: 504')` (`11:26:35`)
- `123` × `GET /page`: `HTTPError('500 Server Error: for url: /page')` (`11:26:05`–`11:27:54`)
- `82` × `GET /{storageName}/options`: `HTTPError('500 Server Error: for url: /{storageName}/options')` (`11:26:10`–`11:27:58`)
- `56` × `GET /{storageName}/options?version`: `HTTPError('500 Server Error: for url: /{storageName}/options?version')` (`11:26:08`–`11:27:57`)
- `40` × `PATCH /{storageName}/options?version`: `HTTPError('500 Server Error: for url: /{storageName}/options?version')` (`11:26:10`–`11:27:56`)

### Прогон №5 — `main`, 1 нода × `2.0 CPU / 1G` (Сценарий A)

**`docker stats --no-stream`:**
- `storage-service-1`: CPU `86.62%` (из `200%`), MEM `584.6MiB / 1GiB (57.09%)`, NET I/O `190MB / 197MB`, PIDS `225`
- `postgres`: CPU `66.27%`, MEM `56.35MiB / 14.43GiB (0.38%)`, NET I/O `77.5MB / 133MB`, PIDS `16`
- `redis`: CPU `3.30%`, MEM `16.68MiB / 14.43GiB (0.11%)`, NET I/O `15MB / 6.12MB`, PIDS `7`

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `/add` | 44135 | 0 | 108.31 | 29 | 1286 | 100 | 160 | 220 | 178.30 | 371.55 | 0 |
| GET | `/page` | 44144 | 0 | 89.53 | 26 | 1249 | 81 | 140 | 190 | 6679.36 | 371.63 | 0 |
| GET | `/{storageName}/options` | 44105 | 0 | 88.86 | 28 | 1244 | 80 | 140 | 200 | 109.70 | 371.30 | 0 |
| GET | `/{storageName}/options?version` | 44152 | 0 | 89.17 | 21 | 1170 | 80 | 140 | 200 | 104.55 | 371.70 | 0 |
| PATCH | `/{storageName}/options?version` | 14970 | 0 | 101.25 | 29 | 1171 | 99 | 150 | 210 | 189.05 | 126.03 | 0 |
| **ALL** | **Aggregated** | **191506** | **0** | **94.54** | **21** | **1286** | **92** | **150** | **200** | **1644.90** | **1612.21** | **0** |

### Прогон №6 — `redislock`, 3 ноды × `1.0 CPU / 512M` (Сценарий A)

**`docker stats --no-stream`:**
- `storage-service-1`: CPU `43.20%`, MEM `364MiB / 512MiB (71.10%)`, NET I/O `147MB / 166MB`, PIDS `100`
- `storage-service-2`: CPU `48.61%`, MEM `466MiB / 512MiB (91.01%)`, NET I/O `151MB / 171MB`, PIDS `272`
- `storage-service-3`: CPU `42.17%`, MEM `368.5MiB / 512MiB (71.98%)`, NET I/O `148MB / 167MB`, PIDS `114`
- `postgres`: CPU `68.63%`, MEM `110MiB / 14.43GiB (0.74%)`, NET I/O `142MB / 323MB`, PIDS `36`
- `redis`: CPU `8.23%`, MEM `5.969MiB / 14.43GiB (0.04%)`, NET I/O `85.4MB / 28.8MB`, PIDS `7`

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `/add` | 39578 | 0 | 135.05 | 27 | 835 | 120 | 230 | 310 | 178.35 | 335.38 | 0 |
| GET | `/page` | 39542 | 0 | 108.42 | 23 | 711 | 94 | 200 | 260 | 7750.93 | 335.07 | 0 |
| GET | `/{storageName}/options` | 39561 | 0 | 106.79 | 26 | 603 | 92 | 200 | 270 | 109.74 | 335.23 | 0 |
| GET | `/{storageName}/options?version` | 39542 | 0 | 106.79 | 24 | 654 | 92 | 200 | 270 | 104.47 | 335.07 | 0 |
| PATCH | `/{storageName}/options?version` | 13445 | 0 | 125.66 | 24 | 752 | 120 | 220 | 310 | 189.13 | 113.93 | 0 |
| **ALL** | **Aggregated** | **171668** | **0** | **115.16** | **23** | **835** | **100** | **210** | **280** | **1890.63** | **1454.68** | **0** |

### Прогон №7b — `redislock`, 3 ноды × `1.0 CPU / 512M` (Сценарий B1, 30 `HotKeyLockUser`, только `HOT POST /add`)

**`docker stats --no-stream`:**
- `storage-service-1`: CPU `17.05%`, MEM `332.5MiB / 512MiB (64.95%)`, NET I/O `252MB / 286MB`, PIDS `96`
- `storage-service-2`: CPU `15.87%`, MEM `382.7MiB / 512MiB (74.74%)`, NET I/O `257MB / 292MB`, PIDS `99`
- `storage-service-3`: CPU `13.81%`, MEM `314.3MiB / 512MiB (61.39%)`, NET I/O `253MB / 287MB`, PIDS `84`
- `postgres`: CPU `24.55%`, MEM `73.96MiB / 14.43GiB (0.50%)`, NET I/O `218MB / 569MB`, PIDS `31`
- `redis`: CPU `6.72%`, MEM `8.457MiB / 14.43GiB (0.06%)`, NET I/O `153MB / 57.1MB`, PIDS `7`

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `HOT POST /add` | 12068 | 0 | 122.22 | 5 | 1957 | 28 | 550 | 970 | 93.44 | 203.27 | 0 |
| **ALL** | **Aggregated** | **12068** | **0** | **122.22** | **5** | **1957** | **28** | **550** | **970** | **93.44** | **203.27** | **0** |

**SQL-проверка консистентности:**
- `ACTUAL`: `1` (`min=13344`, `max=13344`)
- `DEPRECATED`: `13343` (`min=1`, `max=13343`)
- Итого: `13344` записей, пропусков и дублей нет.

### Прогон №8b — `redislock`, 3 ноды × `1.0 CPU / 512M` (Сценарий B2, смешанный: 60 `HotKeyLockUser` + 150 `ApiUser`)

**`docker stats --no-stream`:**
- `storage-service-1`: CPU `43.15%`, MEM `332.4MiB / 512MiB (64.93%)`, NET I/O `365MB / 420MB`, PIDS `100`
- `storage-service-2`: CPU `42.32%`, MEM `368.4MiB / 512MiB (71.95%)`, NET I/O `371MB / 426MB`, PIDS `132`
- `storage-service-3`: CPU `41.69%`, MEM `360.1MiB / 512MiB (70.32%)`, NET I/O `366MB / 420MB`, PIDS `106`
- `postgres`: CPU `68.92%`, MEM `109MiB / 14.43GiB (0.74%)`, NET I/O `336MB / 802MB`, PIDS `36`
- `redis`: CPU `11.48%`, MEM `4.672MiB / 14.43GiB (0.03%)`, NET I/O `252MB / 96.8MB`, PIDS `7`

**`HotKeyLockUser` (60 юзеров):**

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `HOT POST /add` | 10787 | 0 | 313.06 | 5 | 7566 | 33 | 1500 | 2700 | 93.58 | 173.97 | 0 |
| **ALL** | **Aggregated** | **10787** | **0** | **313.06** | **5** | **7566** | **33** | **1500** | **2700** | **93.58** | **173.97** | **0** |

**`ApiUser` (150 юзеров):**

| Method | Name | # Requests | # Fails | Average (ms) | Min (ms) | Max (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Avg size (B) | RPS | Fails/s |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| POST | `/add` | 14675 | 0 | 13.89 | 5 | 559 | 11 | 25 | 48 | 177.90 | 244.58 | 0 |
| GET | `/page` | 14690 | 0 | 8.47 | 1 | 487 | 6 | 19 | 43 | 5155.07 | 244.83 | 0 |
| GET | `/{storageName}/options` | 14682 | 0 | 8.69 | 1 | 500 | 6 | 20 | 45 | 109.91 | 244.69 | 0 |
| GET | `/{storageName}/options?version` | 14678 | 0 | 8.34 | 1 | 500 | 5 | 20 | 41 | 104.31 | 244.63 | 0 |
| PATCH | `/{storageName}/options?version` | 4982 | 0 | 12.48 | 2 | 538 | 10 | 24 | 54 | 188.37 | 83.03 | 0 |
| **ALL** | **Aggregated** | **63707** | **0** | **10.05** | **1** | **559** | **8** | **21** | **45** | **1293.76** | **1061.76** | **0** |

**SQL-проверка консистентности:**
- `ACTUAL`: `1` (`min=10841`, `max=10841`)
- `DEPRECATED`: `10840` (`min=1`, `max=10840`)
- Итого: `10841` записей, пропусков и дублей нет.

### Приложение: ранний прогон при фиксированной подаче ~257 RPS (`main`, `wait_time = between(1, 2)`, 400 юзеров)

| Конфигурация | RPS | Fails | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Max (ms) | CPU нод (%) | CPU Postgres (%) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- |
| 1 нода × 1.0 CPU / 512M | 256.49 | 0 | 5.44 | 3 | 9 | 13 | 513 | 19.40% | 13.50% |
| 2 ноды × 1.0 CPU / 512M | 256.92 | 0 | 4.76 | 4 | 9 | 12 | 90 | 14.19% / 15.77% | 17.73% |
| 3 ноды × 1.0 CPU / 512M | 256.90 | 0 | 4.87 | 4 | 10 | 12 | 66 | 8.46% / 8.68% / 10.15% | 20.03% |
