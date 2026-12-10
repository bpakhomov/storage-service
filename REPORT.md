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
| 1 нода × 0.5 CPU / 512M | `main` | — | — | — | — | — | — | — | — | — | — |
| 1 нода × 1.0 CPU / 512M | `main` | 1559.97 | 493 / 182456 (0.27%) | 103.17 | 95 | 170 | 230 | 1425 | 95.25% | 455.2MiB / 512MiB (88.90%) | CPU и память ноды |
| 1 нода × 2.0 CPU / 1G | `main` | — | — | — | — | — | — | — | — | — | — |

---

## 4. Сравнение блокировок: `pg_advisory_xact_lock` (`main`) vs `Redisson RLock` (`redislock`)

### 4.1 Обычная нагрузка (Сценарий A, 3 ноды × `1.0 CPU / 512M`)

| Метрика | `pg_advisory_xact_lock` (`main`) | `Redisson RLock` (`redislock`) |
| --- | --- | --- |
| Aggregated RPS | 1534.83 (Avg 101.33 ms, p50 94 ms, p95 150 ms) | — |
| `POST /add` RPS / p50 / p95 | 353.90 / 120 ms / 170 ms | — |
| `PATCH` RPS / p50 / p95 | 118.92 / 110 ms / 160 ms | — |
| Fails (%) | 0 / 176819 (0%) | — |
| CPU нод / Postgres / Redis | 36.94–38.07% / 70.88% / 6.59% | — |

### 4.2 Чистый горячий ключ (Сценарий B1, 3 ноды × `1.0 CPU / 512M`)

| Метрика | `pg_advisory_xact_lock` (`main`) | `Redisson RLock` (`redislock`) |
| --- | --- | --- |
| `HOT POST /add` RPS / p50 / p95 | — | — |
| `HOT PATCH` RPS / p50 / p95 | — | — |
| Ошибки (`Failures`) | — | — |
| Консистентность (`ACTUAL` / `min..max` version) | — | — |

### 4.3 Смешанная нагрузка: горячий ключ + обычные запросы (Сценарий B2)

| Метрика | `pg_advisory_xact_lock` (`main`) | `Redisson RLock` (`redislock`) |
| --- | --- | --- |
| `HOT` RPS / Fails | — | — |
| `ApiUser` (`GET /page`, `GET /options`) p50 / p95 / Fails | — | — |
| Консистентность в БД | — | — |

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

### Приложение: ранний прогон при фиксированной подаче ~257 RPS (`main`, `wait_time = between(1, 2)`, 400 юзеров)

| Конфигурация | RPS | Fails | Avg (ms) | p50 (ms) | p95 (ms) | p99 (ms) | Max (ms) | CPU нод (%) | CPU Postgres (%) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- | ---: |
| 1 нода × 1.0 CPU / 512M | 256.49 | 0 | 5.44 | 3 | 9 | 13 | 513 | 19.40% | 13.50% |
| 2 ноды × 1.0 CPU / 512M | 256.92 | 0 | 4.76 | 4 | 9 | 12 | 90 | 14.19% / 15.77% | 17.73% |
| 3 ноды × 1.0 CPU / 512M | 256.90 | 0 | 4.87 | 4 | 10 | 12 | 66 | 8.46% / 8.68% / 10.15% | 20.03% |
