# ВышBuild — Java 21

**«Если зелёное — можно спать»** — учебная микросервисная система для приёма ZIP-архивов с домашними работами и эвристической проверки того, похож ли проект на собираемый.

Система реализована на **Java 21**. Все три серверных приложения — File Store, File Analysis и API Gateway — написаны на Java. Используются встроенные `HttpServer`, `HttpClient`, `java.util.zip`, `Java Compiler API` и стандартная библиотека JDK. Maven и сторонние Java-библиотеки для сборки не нужны.

> Проверка эвристическая: приложение не исполняет и не собирает недоверенный пользовательский код. Для Java-файлов выполняется синтаксический разбор средствами JDK Compiler API.

## Поддерживаемые платформы

| Платформа | Локальная сборка | Тесты | Docker Compose |
|---|---|---|---|
| Windows 10/11, PowerShell 5.1 или PowerShell 7 | `build.cmd` или `build.ps1` | `test-unit.cmd`, `test-e2e.cmd` (или `.ps1`) | Docker Desktop |
| macOS Intel и Apple Silicon, штатный Bash 3.2+ | `build.sh` | `test-unit.sh`, `test-e2e.sh` | Docker Desktop for Mac |
| Linux, Bash | `build.sh` | `test-unit.sh`, `test-e2e.sh` | Docker Engine + Compose v2 |

На всех платформах используется **один и тот же Java-код**, одни Dockerfile и один `docker-compose.yml`. Отличаются только небольшие скрипты-обёртки: PowerShell для Windows и Bash для macOS/Linux. Сборка не зависит от IDE, Maven или Gradle.

Требуется **полный JDK 21 или новее** (не только JRE), поскольку проект использует `javac`, `jar` и Java Compiler API. Для контейнерного запуска дополнительно требуется Docker с Compose v2.

## 1. Быстрый старт на Windows (обязательный вариант)

Открой PowerShell в корневой папке `vyshbuild-java`:

```powershell
java -version
javac -version

# Компиляция пяти JAR и запуск 30 unit/regression-тестов.
# CMD-обёртки сами запускают PowerShell с ExecutionPolicy Bypass только для этого процесса.
.\test-unit.cmd

# Проверка Compose и сборка/запуск трёх микросервисов
docker compose config --quiet
docker compose up --build -d
docker compose ps

# Проверка Gateway и обеих зависимостей
Invoke-RestMethod http://localhost:8080/health/deps | ConvertTo-Json -Depth 10

# 14 HTTP E2E-тестов (контейнеры должны быть запущены)
.\test-e2e.cmd
```

Если нужно только собрать JAR без тестов, выполни `.\build.cmd`. При желании можно запускать `.ps1` напрямую, предварительно разрешив выполнение скриптов только в текущем окне: `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force`. PowerShell-скрипты сохранены в UTF-8 с BOM для совместимости с Windows PowerShell 5.1.

## 1.1. Быстрый старт на macOS

Требуется JDK 21 или новее, Docker Desktop for Mac и `curl` (обычно уже установлен). Поддерживаются Mac на Intel и Apple Silicon. Открой Terminal в корневой папке `vyshbuild-java`:

```bash
java -version
javac -version

# Компиляция пяти JAR и запуск 30 unit/regression-тестов
bash ./test-unit.sh

# Сборка/запуск трёх микросервисов
docker compose config --quiet
docker compose up --build -d
docker compose ps

# Проверка Gateway и обеих зависимостей
curl -fsS http://localhost:8080/health/deps

# 14 HTTP E2E-тестов (контейнеры должны быть запущены)
bash ./test-e2e.sh
```

Скрипт `build.sh` совместим со штатным Bash 3.2 в macOS: он не использует `mapfile`/`readarray`. Запуск через `bash` не требует отдельной команды `chmod`.

## 1.2. Быстрый старт на Linux

Установи JDK 21 или новее, Docker Engine и Docker Compose v2. Из корня проекта выполни те же Bash-команды, что и на macOS:

```bash
bash ./test-unit.sh
docker compose up --build -d
bash ./test-e2e.sh
```

## Доступ после запуска

- Главная страница: http://localhost:8080/
- Swagger UI: http://localhost:8080/docs
- OpenAPI: http://localhost:8080/openapi.yaml
- Состояние сервисов: http://localhost:8080/health/deps

Swagger UI загружает библиотеку с CDN; при отсутствии интернета используйте OpenAPI YAML и Postman-коллекцию.

### Сборка без Docker на Windows

```powershell
.\build.cmd
```

### Сборка без Docker на macOS/Linux

```bash
bash ./build.sh
```

Оба скрипта создают одинаковый набор артефактов в общей папке `build/`: `common.jar`, `file-store.jar`, `file-analysis.jar`, `gateway.jar` и `tests.jar`.

## 2. Архитектура и ответственность сервисов

```mermaid
flowchart TD
    U[Студент / преподаватель] --> G[API Gateway :8080]
    G -->|POST /files| S[File Store :8081]
    G -->|POST /analyze| A[File Analysis :8082]
    A -->|GET /files/{fileId}| S
    S --> FS[(Файлы + JSON-метаданные)]
    A --> R[(JSON-отчёты)]
    G --> J[(Журнал компенсаций)]
```

Снаружи опубликован только Gateway. Store и Analysis доступны в общей внутренней сети Docker Compose.

### File Store

**Ответственность:** хранение и выдача файлов/артефактов. Сервис не знает о студентах, заданиях и отчётах.

- `POST /files` — принять multipart-файл;
- `GET /files/{fileId}` — скачать архив;
- `GET /files/{fileId}/meta` — получить метаданные;
- `DELETE /files/{fileId}` — удалить файл (идемпотентный DELETE для безопасной компенсации);
- `GET /health` — liveness.

Для файла сохраняются UUID, очищенное имя, размер, SHA-256, MIME type и время приёма. Файл записывается во временный `.part`, затем атомарно переименовывается; JSON-метаданные публикуются последними. При старте выполняется очистка старых временных и осиротевших файлов.

### File Analysis

**Ответственность:** анализ архива, хранение отчётов и аналитические запросы. Самостоятельно скачивает файл у Store по `fileId`.

- `POST /analyze` — синхронный анализ и сохранение отчёта;
- `GET /reports/{reportId}` — получить отчёт;
- `GET /submissions/{submissionId}/report` — найти отчёт по идентификатору сдачи;
- `GET /assignments/{assignmentId}/reports` — сводка, фильтры и пагинация;
- `GET /health` — liveness.

Отчёты хранятся в отдельных JSON-файлах внутри собственного каталога `/data/reports`. Запись выполняется атомарным перемещением временного файла. Внутренней общей БД с Store/Gateway нет.

### API Gateway

**Ответственность:** единая точка входа, валидация, синхронная оркестрация, преобразование ошибок и пользовательские страницы.

- принимает сдачу и вызывает Store, затем Analysis;
- проксирует чтение отчётов, метаданных и файлов;
- предоставляет HTML-карточку билда и dashboard преподавателя;
- передаёт `X-Request-Id` во все межсервисные вызовы;
- использует timeouts, повтор только идемпотентных вызовов и circuit breaker;
- ведёт отдельный долговечный журнал задач компенсации. Это не общая бизнес-БД: в нём находятся только незавершённые операции удаления временно сохранённых файлов.

## 3. Сценарий сдачи end-to-end

1. Студент отправляет `POST /submissions` с `studentId`, `assignmentId` и файлом в multipart-поле `file`.
2. Gateway валидирует метаданные, вычисляет SHA-256 содержимого и проверяет `Idempotency-Key`, если заголовок передан.
3. Gateway синхронно вызывает `File Store: POST /files`.
4. Store сохраняет ZIP и возвращает `fileId`, `filename`, `size`, `sha256` и остальные метаданные.
5. Gateway синхронно вызывает `File Analysis: POST /analyze`, передавая идентификатор сдачи и SHA-256.
6. Analysis скачивает архив у Store, повторно вычисляет SHA-256 и сравнивает его с переданным значением. При совпадении выполняет эвристики, формирует и сохраняет build report.
7. Gateway возвращает клиенту идентификаторы, файл, отчёт и ссылки на последующие действия.

**HTTP 201 возвращается и для красного билда.** Сдача успешно принята, а `report.success=false` означает, что именно проверка проекта не пройдена. Техническая ошибка при вызове микросервиса возвращается соответствующим HTTP-кодом и объектом `error`.

### Идемпотентность

`Idempotency-Key` — необязательный UUID, который становится `submissionId`.

- Повтор с тем же ключом, студентом, заданием, именем файла и SHA-256 возвращает `200` и прежний результат с `Idempotent-Replay: true`.
- Тот же ключ с другим студентом, заданием, именем файла **или содержимым файла** возвращает `409 IDEMPOTENCY_KEY_REUSED`.
- Сравнение SHA-256 выполняется до загрузки файла в Store, если отчёт с таким ключом уже существует.
- При конкурентных запросах, которые одновременно прошли предварительный поиск, Analysis атомарно фиксирует только один отчёт по `submissionId`; Gateway сверяет результат, а лишний файл удаляет через компенсацию.
- Без заголовка каждый запрос получает новый UUID и считается новой попыткой.

Analysis повторно проверяет уникальность `submissionId` и сравнивает payload, поэтому защита не зависит только от поведения Gateway.

## 4. Ошибки и компенсация при отказах

Ошибки возвращаются в едином формате:

```json
{
  "error": {
    "code": "SERVICE_UNAVAILABLE",
    "message": "Сервис file-analysis недоступен",
    "service": "file-analysis",
    "details": {
      "stage": "analysis",
      "submissionId": "...",
      "fileSaved": true,
      "hint": "Файл находится в журнале компенсации и будет проверен после восстановления сервисов"
    }
  },
  "requestId": "..."
}
```

| Ситуация | Поведение |
|---|---|
| Store недоступен до приёма файла | Gateway возвращает `503`; файл не сохранён, можно повторить запрос |
| Analysis недоступен после сохранения файла | Gateway фиксирует компенсацию в журнале и пытается удалить файл сразу |
| Store недоступен во время запроса Analysis | Analysis возвращает ошибку с `service=file-store`; Gateway не путает отказ зависимости с отказом самого Analysis |
| Store недоступен и при компенсации | Задача остаётся в `/data/compensations`; фоновый reconciler повторяет операцию каждые 5 секунд |
| Вызов Analysis завершился таймаутом или неоднозначной 5xx | Gateway сначала сверяет, не появился ли отчёт; журнал не удаляет файл, пока не проверит состояние сдачи |
| Отчёт уже существует и ссылается на тот же файл | Задача компенсации снимается без удаления файла |
| Отчёт существует, но ссылается на другой файл | Дублирующий файл удаляется |
| Отчёта нет после восстановления Analysis | Файл удаляется, запись журнала снимается |
| Сервис недоступен при чтении | Клиент получает понятный `503`/`504`, а не молчаливый обрыв |

Журнал хранится в отдельном Docker volume `gateway-data`, поэтому очередь компенсации переживает перезапуск Gateway. Запись об удалении снимается только после подтверждённого удаления (или `404`) либо после подтверждения, что файл принадлежит уже сохранённому отчёту.

Gateway централизованно преобразует `ServiceCallException` в единый ответ `503`/`504` для всех межсервисных вызовов, включая предварительную проверку `Idempotency-Key` и первичную загрузку в Store. Поэтому отказ зависимости не превращается в общий `500 INTERNAL_ERROR`.

Circuit breaker: по умолчанию три подряд сбоя открывают breaker на 10 секунд; после cooldown разрешается одна пробная попытка. Таймауты и порог настраиваются переменными окружения.

## 5. Алгоритм эвристической проверки

Архив не распаковывается в рабочую директорию, а пользовательский код не запускается. В проекте заданы ограничения: до 20 МБ входного файла, до 5000 файлов в ZIP и до 200 МБ объявленного распакованного размера. Для чтения отдельного исходника берётся не более 512 КБ, число анализируемых файлов ограничено 300, а дорогие проверки имеют общий временной бюджет.

| Проверка | Уровень | Правило |
|---|---|---|
| `NON_EMPTY` | error | Архив не нулевого размера |
| `VALID_ARCHIVE` | error | Имя оканчивается на `.zip`, центральный каталог ZIP читается |
| `SAFE_ARCHIVE` | error | Ограничения на число файлов и распакованный размер; нет `../`, абсолютных путей и подозрительной степени сжатия |
| `HAS_SOURCES` | error | Есть исходники (`.java`, `.kt`, `.go`, `.cs`, `.py`, `.js`, `.ts`, `.c`, `.cpp`, `.h`, `.rs`) |
| `BUILD_MANIFEST` | error | Найден `pom.xml`, `build.gradle*`, `go.mod`, `*.csproj`, `package.json`, `requirements.txt`, `CMakeLists.txt`, `Makefile`, `Cargo.toml` и т. п. |
| `MANIFEST_MATCHES_SOURCES` | error | Найденный манифест соответствует хотя бы одному языку исходников |
| `ENTRY_POINT` | error | Найдена точка входа: для Java — `static void main(...)`, для других поддерживаемых языков — соответствующий характерный шаблон |
| `SYNTAX_SANITY` | error | Java-файлы проходят синтаксический разбор `JavacTask.parse()` из JDK Compiler API |
| `BRACE_BALANCE` | warning | Скобки сбалансированы с пропуском комментариев и строк |
| `README` | warning | Найден README |
| `TESTS` | warning | Найден тестовый каталог или файл теста |
| `NO_BUILD_ARTIFACTS` | warning | Нет `target/`, `node_modules/`, `obj/`, `__pycache__/`, типичных build-каталогов и бинарных артефактов |

`SYNTAX_SANITY` выполняет синтаксический разбор именно Java-файлов. Для других языков структурные эвристики остаются, но их полноценный компилятор/интерпретатор не запускается. Наличие `pom.xml` само по себе не доказывает, что зависимости разрешаются и проект реально компилируется.

Итог `SUCCESS` выставляется, если не провалена ни одна проверка уровня `error`. Предупреждения снижают score, но не делают билд красным. Проверка, для которой не выполнено предусловие, получает `SKIPPED`.

## 6. API и визуализация

Swagger/OpenAPI и Postman описывают/демонстрируют ключевые маршруты:

| Метод и путь | Назначение |
|---|---|
| `POST /submissions` | Принять сдачу, сохранить ZIP и запустить анализ |
| `GET /submissions/{id}` | Сдача и отчёт |
| `GET /reports/{id}` | Отчёт по идентификатору |
| `GET /assignments/{id}/reports` | Сводка, фильтры `latest`, `studentId`, `status`, пагинация и `details=false` |
| `GET /files/{id}` | Скачать архив |
| `GET /files/{id}/meta` | Метаданные архива |
| `GET /reports/{id}/card` | HTML-карточка билда с score и журналом проверок |
| `GET /assignments/{id}/dashboard` | HTML-дашборд для преподавателя |
| `GET /health` и `/health/deps` | Состояние Gateway и зависимостей |

## 7. Тестирование

### Unit и регрессионные тесты

Запуск на Windows:

```powershell
.\test-unit.cmd
```

Запуск на macOS/Linux:

```bash
bash ./test-unit.sh
```

Ожидаемый итог: `30 passed, 0 failed`. В набор входят позитивный Java ZIP, пустой архив, ZIP без исходников/манифеста/точки входа, несовпадение манифеста и языка, синтаксическая ошибка Java, path traversal, некорректный ZIP, JSON-кодек, атомарное сохранение отчёта, повторный ключ с другим SHA-256 и восстановление компенсации после возвращения Store/Analysis.

### End-to-end тесты

Сначала запусти систему через `docker compose up --build -d`, затем:

Windows:

```powershell
.\test-e2e.cmd
```

macOS/Linux:

```bash
bash ./test-e2e.sh
```

Smoke-тест проверяет здоровье зависимостей, зелёную и красную сдачи, получение отчёта/сдачи, идемпотентный replay, `409` для другого содержимого, метаданные и скачивание файла, HTML-карточку и дашборд. Ожидаемый итог: `14 passed, 0 failed`.

### Проверка отказов сервисов вручную

Эти сценарии проверяют требование ТЗ о понятной ошибке при падении зависимости и отложенной компенсации. Выполнять после `docker compose up --build -d`.

1. Останови Store: `docker compose stop file-store`. Отправь `samples/good-java.zip` через `POST /submissions`. Gateway должен вернуть HTTP `503` с `error.code=SERVICE_UNAVAILABLE` и `error.service=file-store`, а не `500`. Затем выполни `docker compose start file-store`.
2. Останови Analysis: `docker compose stop file-analysis`. Отправь новую сдачу без заголовка `Idempotency-Key`, чтобы запрос дошёл до сохранения файла в Store. Gateway должен вернуть HTTP `503`, `error.service=file-analysis`, `details.fileSaved=true`; задача очистки будет сохранена в журнале компенсации. Затем выполни `docker compose start file-analysis`.
3. После восстановления Analysis проверь `GET /health`: `pendingCompensations` должен вернуться к `0` после удаления осиротевшего файла.

Для проверки можно использовать `curl` (на Windows также доступен `curl.exe`):

```bash
curl -i -F "studentId=outage_test" -F "assignmentId=hw-java" -F "file=@samples/good-java.zip" http://localhost:8080/submissions
```

Используй разные `studentId` для каждого сценария.

### Postman

Импортируйте `postman/VyshBuild.postman_collection.json`. Запускайте коллекцию из корня проекта, чтобы Postman разрешил пути к файлам `samples/*.zip`. Коллекция включает Java-пример, Go-пример, отрицательные архивы, повторные сдачи, проверки идемпотентности и ключевые GET-маршруты.

## 8. Сборка, остановка и данные

```bash
# Проверить Dockerfile и Compose сборкой без кеша
docker compose build --no-cache

# Запустить
docker compose up -d

# Смотреть логи
docker compose logs -f

# Остановить контейнеры, сохранив данные
docker compose down

# Удалить контейнеры и ВСЕ volumes с файлами, отчётами и журналом компенсаций
docker compose down -v
```

Персистентные каталоги: `store-data` (файлы и метаданные), `analysis-data` (отчёты), `gateway-data` (журнал компенсаций). Не используйте `down -v`, если хотите сохранить данные.

## 9. Структура репозитория

```text
common/src/main/java/       Общий JSON/HTTP-кодек на JDK
file-store/                 Java File Store и Dockerfile
file-analysis/               Java Analysis, ArchiveAnalyzer, ReportRepository
gateway/                     Java Gateway, web/, openapi.yaml, Dockerfile
tests/                       Java unit/regression и end-to-end smoke tests
samples/                     ZIP-примеры для позитивных и негативных сценариев
postman/                     Postman collection
build.cmd / build.ps1       Сборка JAR на Windows
build.sh                     Сборка JAR на macOS/Linux без Maven
test-unit.cmd / test-unit.ps1  Unit/regression-тесты на Windows
test-unit.sh                   Unit/regression-тесты на macOS/Linux
test-e2e.cmd / test-e2e.ps1    HTTP E2E-тесты на Windows
test-e2e.sh                   HTTP E2E-тесты на macOS/Linux
docker-compose.yml           Запуск трёх микросервисов
AUDIT.md                     Результаты аудита и список проверок
```
