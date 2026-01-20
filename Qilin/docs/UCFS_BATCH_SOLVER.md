# Batch‑solver на базе UCFS/GLL для Qilin (`-pta=insens -se`)

Этот документ описывает реалистичный план интеграции “batch solver” (решатель points‑to через GLL/CFL) в Qilin **только** для режима:

- `-pta=insens` (context‑insensitive)
- `-se` (single entrypoint)

Цель: получить работающий (пусть и медленный) альтернативный солвер, который:
1) строит constraints‑граф (PAG) силами Qilin,
2) решает points‑to через UCFS `PointsToAliasFlowsToGrammar`,
3) итеративно доходит до фикс‑пойнта по callgraph/constraints.

## 1) Что уже есть в репозитории (PoC‑база)

Уже реализованы строительные блоки, на которых удобно строить batch‑solver:

- Экспорт constraints‑графа Qilin в DOT UCFS‑формата: `qilin.core/src/qilin/core/ucfs/UcfsConstraintsExporter.java`.
- Драйвер запуска/сравнения: `qilin.pta/src/driver/UcfsPoC.java`.
- UCFS CLI‑раннер под `PointsToAliasFlowsToGrammar`: `UCFS/solver/src/main/kotlin/org/ucfs/cli/UcfsPointsToRunner.kt`.
- Инструкция и эталонный кейс: `poc/qilin_ucfs_compare_wcreate2/HOWTO.md`.

PoC уже показывает, что на фиксированном графе пары `(var,heap)` могут совпадать 1‑в‑1.

## 2) Почему “batch” = итерации (и где сложность)

В Qilin (как и в классическом on‑the‑fly PTA) **callgraph и points‑to взаимозависимы**:

- чтобы построить edges вызовов по виртуальным вызовам, нужен points‑to receiver’а,
- но чтобы получить points‑to, нужно обработать reachable методы, которые определяются callgraph’ом.

Текущий `qilin.core/src/qilin/core/solver/Solver.java` решает это **инкрементально**, смешивая:
- propagation points‑to,
- добавление новых constraints (`pag.addEdge(...)`),
- dispatch виртуальных вызовов (`CallGraphBuilder`),
- (опционально) dispatch исключений (`ExceptionHandler`).

Batch‑solver, который каждый раз “решает всё целиком через UCFS”, почти неизбежно будет выглядеть как внешний цикл “до фикс‑пойнта”.

## 3) Какой контракт должен выполнить новый солвер в Qilin

Минимальный контракт для интеграции:

1) После `pta.run()` должны быть заполнены points‑to множества в `VarNode.getP2Set()` так, чтобы:
   - `pta.reachingObjects(Local)` и `pta.reachingObjects(VarNode)` работали корректно,
   - статистика/дампы, которые читают p2set’ы, не ломались.

2) Должны быть добавлены call edges и reachable методы так, как это делает `CallGraphBuilder`:
   - статические вызовы (`addStaticEdge`) можно обработать сразу,
   - виртуальные (`virtualCallDispatch`) — по points‑to receiver’ов.

3) Для целевого режима **`-pta=insens -se`** можно сознательно ограничиться:
   - без context‑sensitivity (контекст всегда `emptyContext()`),
   - без `DynamicInvokeExpr` (как и сейчас в `Solver`),
   - желательно выключить `preciseExceptions` на первом этапе (иначе нужно поддержать ещё один dispatch‑контур).

## 4) Архитектура batch‑solver (предлагаемый дизайн)

### 4.1 Новый Propagator

Добавить новый класс, например:

- `qilin.core/src/qilin/core/solver/UcfsBatchSolver.java` (`extends Propagator`)

Он будет:
- строить/расширять PAG (через те же механизмы, что и `Solver.processStmts(...)`),
- запускать UCFS‑решение по текущему PAG,
- “материализовывать” points‑to обратно в p2set’ы узлов,
- делать dispatch виртуальных вызовов/исключений,
- повторять, пока не наступит фикс‑пойнт.

### 4.2 Как выбрать этот солвер только для `-pta=insens -se`

Есть два практичных варианта:

**Вариант A (минимальные изменения):** добавить флаг в конфиг и ветку в `BasePTA.getPropagator()`.
- Точка: `qilin.pta/src/qilin/pta/tools/BasePTA.java:59`
- Логика:
  - если `ptaPattern` = `insens` и включён `-se` и включён новый флаг (например `--solver=ucfs`), вернуть `new UcfsBatchSolver(this)`,
  - иначе вернуть текущий `new Solver(this)`.

**Вариант B (чище по архитектуре):** добавить отдельный PTA‑класс (например `UcfsSpark extends Spark`) и выбирать его в `driver/PTAFactory`.
- Тогда основной код `BasePTA` не трогаем, но добавляем новый “инструмент” для `INSENS`.

Для первого прототипа обычно быстрее вариант A.

## 5) Итеративный алгоритм (фикс‑пойнт)

Ниже схема “как сделать медленно, но правильно”.

### 5.1 Подготовка очередей/сбор вызовов

Как в `Solver`, нам нужны:
- очередь reachable методов (`rmQueue`) — `CallGraphBuilder` уже умеет пушить туда новые методы;
- список виртуальных call‑sites (либо через те же очереди/карты `CallGraphBuilder`, либо через копирование логики `Solver.recordCallStmts(...)`).

Самый простой путь: **переиспользовать код `Solver.processStmts(...)`**, вынеся его в общий helper:

- например, сделать новый класс `qilin.core/src/qilin/core/solver/ConstraintCollector.java`
  - `processStmts(...)`
  - `recordCallStmts(...)`
  - `recordThrowStmts(...)`
  - `addToPAG(...)`

Тогда `Solver` и `UcfsBatchSolver` смогут использовать один и тот же сбор constraints/call‑sites.

### 5.2 Внешний цикл (псевдокод)

```
init reachable methods (cgb.initReachableMethods)

do {
  // A) добрать constraints для новых reachable методов
  processStmts(rmQueue)

  // B) решить points-to через UCFS на текущем PAG
  pairs = ucfsSolve(pag)          // Set<(VarNode, AllocNode)>
  pairs = typeFilter(pairs)       // PTAUtils.castNeverFails(...)
  changedPts = materialize(pairs) // залить в VarNode.getP2Set()

  // C) используя текущий points-to, добавить новые call edges
  changedCalls = dispatchVirtualCallsUsingCurrentPts()

  // D) (опционально) dispatch исключений
  changedEx = dispatchExceptionsUsingCurrentPts()

  // цикл продолжается, если добавились новые reachable методы/call edges
  // ИЛИ если изменился points-to.
} while (changedPts || changedCalls || changedEx || rmQueueNotEmpty)
```

Где “изменился points‑to” удобно считать по:
- росту общего количества пар,
- либо по hash/версии для каждого VarNode.

### 5.3 Что такое `ucfsSolve(pag)` в интеграции

Технически есть 2 пути:

**Этап 1 (самый быстрый к внедрению): subprocess как в PoC**
- Использовать `UcfsConstraintsExporter` → `constraints.dot`
- Запустить `UCFS/gradlew :solver:run --args="--input ... --out ..."`
- Прочитать `ucfs_points_to.tsv`

Плюсы: минимально рискованно и быстро сделать.
Минусы: очень медленно на больших графах, сложнее деплоить, больше I/O.

**Этап 2 (желательно для нормальной интеграции): in‑process UCFS**
- Подключить UCFS solver как зависимость (composite build / subproject / published jar).
- Строить `InputGraph<Int, TerminalInputLabel>` в памяти (без DOT).
- Запускать `Gll.gll(grammar.rsm, graph).parse()` и собирать пары.

Плюсы: быстрее, меньше внешних зависимостей.
Минусы: надо аккуратно организовать сборку (Gradle), версии Kotlin/JVM и т.п.

## 6) Материализация результата обратно в Qilin

Qilin хранит points‑to внутри `VarNode.getP2Set()` (обычно `DoublePointsToSet`).

Для batch‑solver логично сделать так:
- на каждой итерации пересобирать p2set “целиком”:
  - очистить `oldSet/newSet` (или создать новый `DoublePointsToSet` если архитектура позволяет),
  - залить все `AllocNode` из UCFS‑результата,
  - `newSet` оставить пустым.

Почему так:
- batch‑solver не использует “дельты” как текущий `Solver`,
- но остальной код Qilin ожидает, что `reachingObjects(...)` читает p2set’ы из узлов.

Важно: применять тот же type filtering, что и в Qilin:
- эквивалентно `PTAUtils.castNeverFails(heapType, varType)`
- иначе будут систематические “extra” по сравнению с текущим `Solver`.

## 7) Dispatch виртуальных вызовов в batch‑solver

В текущей архитектуре уже есть всё, что нужно:

- call‑site’ы собираются как `VirtualCallSite` и ассоциируются с receiver‑узлом в `CallGraphBuilder`.
- dispatch делается `cgb.virtualCallDispatch(pointsToSetInternal, site)`, который вызывает `dispatch(...)` и добавляет call edges.

В batch‑solver после materialize points‑to:
- пройти по всем receiver’ам, для которых есть call‑site’ы,
- взять их текущий p2set (`receiver.getP2Set().getOldSet()`),
- вызвать `cgb.virtualCallDispatch(...)` для каждого `VirtualCallSite`.

Любой новый call edge автоматически:
- добавит reachable method в `rmQueue`,
- добавит edges передачи параметров/возврата через `pag.addEdge(...)` (см. `CallGraphBuilder.processCallAssign`).

Это и есть “мост” между UCFS points‑to и расширением PAG.

## 8) Ограничения первого прототипа (и как расширять)

Что почти наверняка придётся решать по мере роста программ:

- **Направление рёбер load/store/assign**: в PoC граф симметризован (рёбра в обе стороны), это удобно, но может давать лишние выводы. Для production‑варианта лучше привести ориентацию к той, для которой грамматика корректна.
- **Массивы**: часто моделируются как “псевдо‑поле” `[]`. Можно добавить `load_arr`/`store_arr` и включить это как ещё одно поле в грамматику.
- **Статические поля**: обычно уже укладываются в assign/alloc через `GlobalVarNode`, но важно проверить.
- **Исключения (`preciseExceptions`)**: потребуют ещё одного dispatch‑контура (аналогично виртуальным вызовам).
- **Производительность**: полная перезапуск‑парсинга на каждой итерации — плохо масштабируется; следующий шаг — инкрементальность или хотя бы мемоизация/переиспользование графа и полей.

## 9) Мини‑план работ (реалистичный)

1) Выделить/переиспользовать сбор constraints (`processStmts`‑часть) без дублирования кода.
2) Реализовать `UcfsBatchSolver` с внешним циклом (subprocess UCFS как на PoC).
3) Добавить флаг выбора солвера и проверки “только `insens + se`”.
4) Добавить регрессионные прогоны на PoC‑кейсах (`scripts/run_ucfs_compare_wcreate2.sh` и `scripts/run_ucfs_poc.sh`) + ещё 1‑2 небольших примера.
5) После стабилизации — перейти на in‑process UCFS (ускорение и упрощение запуска).

