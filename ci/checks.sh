#!/usr/bin/env bash
# Полный набор проверок. Запускается в CI и локально перед коммитом.
#
# Питоновские зависимости — ci/requirements.txt:
#   python3 -m venv .venv && .venv/bin/pip install -r ci/requirements.txt
#   PATH="$PWD/.venv/bin:$PATH" bash ci/checks.sh
# Числа проверок НЕ задаются в скрипте: они берутся из вывода эталонов.
# Захардкоженное число однажды скрыло эталон, который не выполнялся вовсе.
set -euo pipefail
cd "$(dirname "$0")/.."

echo "== контракт выката =="; python3 ci/test_deploy_contract.py

echo "== схемы v2 (истина YAML) ==" ; python3 tools/v2/gen_schemas.py --check
# Вторая истина поля знаний: правила образования понятий (identity, conflict_on,
# must_link). Рядом со схемами, потому что расходится так же молча.
echo "== онтология формирования (истина YAML) ==" ; python3 tools/v2/gen_ontology.py --check
echo "== полка моделей (из поставки) ==" ; python3 tools/v2/gen_models_shelf.py --check
echo "== связность полок ДЗЗ ==" ; python3 tools/v2/test_eo_shelves.py
echo "== мероприятия сцен (из полки ЖЦ) ==" ; python3 tools/v2/gen_phase_activities.py --check
echo "== шаблон Phase A (из БП-PA и полки Романова) ==" ; python3 tools/v2/gen_phase_a_template.py --check
echo "== полка процессов СИ (из конфигурации SEMP) ==" ; python3 tools/v2/gen_process_catalog.py --check
echo "== шаблоны SEMP/OpsCon/ICD (из БП-PA и ДОКУМЕНТЫ-2) ==" ; python3 tools/v2/gen_phase_a_documents.py --check
echo "== шаблоны FAD/FA (из поставки) ==" ; python3 tools/v2/gen_document_templates.py --check
echo "== полка единиц (из справочника, пакет 07) ==" ; python3 tools/v2/gen_units_shelf.py --check
echo "== сид словаря (из истин и полок) ==" ; python3 tools/v2/gen_glossary_seed.py --check
echo "== слова следующего шага ==" ; python3 tools/v2/validate_next_steps.py
echo "== схемы =="              ; python3 tools/validate_schemas.py
echo "== трассировка ТЗ =="     ; python3 tools/validate_trace.py
echo "== эталоны против схем ==" ; python3 tools/validate_spec_schema.py
echo "== обход кода клиента ==" ; python3 tools/validate_web_no_math.py
# Подключённость (STEP-16 §1.1): посчитанное обязано доходить до экрана.
# Проверка блокирующая с первого коммита шага — иначе код снова начнёт
# накапливаться мимо системы, а тесты останутся зелёными.
echo "== подключённость =="  ; python3 ci/wiring.py
echo "== идентификаторы =="   ; python3 ci/literals.py
# МВП-П1 §2.3: маркерный элемент без текста обязан нести подсказку
echo "== подсказки =="        ; python3 tools/validate_tooltips.py
# Блокер З-01 (прогон 04.09): нативные диалоги браузера подавляются во
# встроенном контексте и молча отменяют действие — подтверждение своим окном
echo "== диалоги =="          ; python3 tools/validate_no_native_dialogs.py
# Шип 3 прогона 04.09: в тексте интерфейса нет служебных слов языка и имён
# видов латиницей — вид называется по-русски из словаря
echo "== текст интерфейса ==" ; python3 tools/validate_ui_text.py
# Шип 2 (дизайн): капслок в подписях, усечение без подсказки, декоративные
# строки, третья колонка у инженера — список исключений пуст.
echo "== сторожа дизайна ==" ; python3 tools/validate_design_guards.py
# Сборка проекта-примера: хук после раннего возврата валил ВЕСЬ клиент
# (React #310) — экран «Нужды и их сервисы» уносил рейку целиком
echo "== порядок хуков ==" ; python3 tools/validate_hooks_order.py
echo "== расчёты примера ==" ; python3 tools/validate_example_models.py
echo "== значения примера ==" ; python3 tools/validate_example_values.py
echo "== рамка ведения =="    ; python3 tools/validate_task_frame.py
echo "== схема потока =="     ; python3 tools/validate_flow_computed.py
echo "== Гант библиотекой ==" ; python3 tools/validate_gantt_library.py
echo "== печать без ключей ==" ; python3 tools/validate_print_keys.py
echo "== одно дерево носителей ==" ; python3 tools/validate_one_tree.py
echo "== граф библиотекой ==" ; python3 tools/validate_graph_library.py
echo "== Capella только чтение ==" ; python3 tools/validate_capella_readonly.py
echo "== реестр маршрутов ==" ; python3 tools/routes_registry.py --check
# Правила владельца 08.09 (ПРИЁМКА-KNOWLEDGE-REMARKS): критерий готовности
# только читает; у вида реестра один сериализатор.
echo "== критерий только читает ==" ; python3 tools/validate_checks_readonly.py --selftest && python3 tools/validate_checks_readonly.py
echo "== один сериализатор на вид ==" ; python3 tools/validate_one_serializer.py --selftest && python3 tools/validate_one_serializer.py
# Справочник единиц (решение ранга ADR): unit-строки ∈ справочнику
echo "== формат обмена вне ядра ==" ; python3 tools/validate_no_reqif_in_core.py
echo "== поверхность у выхода сцены ==" ; python3 tools/validate_scene_surfaces.py
# 21.09: §3 FAD напечатал одиннадцать прочерков — запрос просил у вида
# «ограничение» поля «text»/«category», которых у него нет. Колонка не
# кричит, она печатает прочерк, и документ уходит на точку пустым.
echo "== печать просит поля вида ==" ; python3 tools/validate_document_queries.py
# Истина 21-09, write_rules.schema_on_write: поле вне схемы вида — отказ. Допуск
# поимённый (ресурс ядра write-allowance.json), и он обязан только таять.
echo "== допуск сторожа записи ==" ; python3 tools/validate_write_allowance.py
echo "== единицы =="          ; python3 tools/validate_units.py && python3 tools/validate_units.py --selftest
# Метки перечней (enum_labels): ключ — перечень истины, метка — его значение, код без слов — храповиком.
echo "== метки перечней ==" ; python3 tools/validate_enum_labels.py
# Сравнение постановки с эталоном (ПМИ-8, мера КТ1 · 2): ключ, словарь, лексика, спорные пары, эталон к n:m.
echo "== сравнение постановки ==" ; python3 tools/compare_formulation.py --selftest

# StrictDoc-канал (ADR-049, ADR-064): детерминизм и круговой обмен. Собственный
# ReqIF снесён 09.09.2026 по пяти «да» сверки каналов на данных стенда
# (tools/check_reqif_equivalence.py --old --new --new2 — файлами, запись в
# docs/tz/v2/отчёты/ШИП-F-ОТЧЁТ.md). Требует пакета strictdoc — CI его ставит.
if python3 -c 'import strictdoc' 2>/dev/null; then
  echo "== StrictDoc-канал: детерминизм и круговой обмен =="; python3 tools/check_sdoc_roundtrip.py
else
  echo "== StrictDoc-канал == детерминизм и полнота проверены без пакета; экспорт/импорт ПРОПУЩЕНЫ (pip install strictdoc==0.29.0)"; python3 tools/check_sdoc_roundtrip.py
fi

echo "== дизайн v2: три размера, один акцент, тест действия =="
python3 tools/validate_v2_design.py

echo "== исполняемые эталоны =="
total=0
for f in spec/*.py; do
  out=$(python3 "$f" | tail -1)
  n=$(echo "$out" | grep -oE '[0-9]+' | head -1)
  printf '   %-32s %s\n' "$(basename "$f" .py)" "$out"
  total=$((total + n))
done
echo "   ВСЕГО ПРОВЕРОК: $total"

# Ядро: в CI JDK есть и gradle зовётся напрямую; на машине разработчика
# JDK нет намеренно (решение проекта: gradle только в контейнере), поэтому
# тот же прогон идёт через ops/test-local.sh. Пропуск — только если нет ни
# JDK, ни докера, и тогда он ОБЪЯВЛЯЕТСЯ: молчаливо пропущенная проверка
# однажды уже скрыла невыполнявшийся эталон.
if [ -f gradlew ]; then
  # Каталог файлов исходных документов: без переменной сервер берёт /files —
  # он есть в контейнере стенда, но не на машине тестов. Тесты кладут во времянку.
  export ORBITA_FILES_DIR="${ORBITA_FILES_DIR:-$(mktemp -d)}"
  if java -version >/dev/null 2>&1; then
    echo "== сборка и тесты ядра ==" ; ./gradlew test
    echo "== регрессия производительности (TZ-COM-004) ==" ; ./gradlew perfCheck
  elif docker info >/dev/null 2>&1; then
    echo "== сборка и тесты ядра (в контейнере: JDK на хосте нет) =="
    ops/test-local.sh
    echo "== регрессия производительности (TZ-COM-004) ==" ; ops/test-local.sh :perfCheck
  else
    echo "== сборка и тесты ядра == ПРОПУЩЕНО: нет ни JDK на хосте, ни докера"
    exit 1
  fi
fi

# Клиент: типы обязаны сходиться с формами ответов API. Пропуск объявляется
# явно — молчаливо пропущенная проверка однажды уже скрыла невыполнявшийся эталон.
if [ -d web/node_modules ]; then
  echo "== типы клиента ==" ; (cd web && npm run --silent typecheck)
  # Т-1: модель реестра (дубль ID, конфигуратор=факт, разрывы) — vitest
  echo "== тесты клиента ==" ; (cd web && npm run --silent test)
else
  echo "== типы клиента == ПРОПУЩЕНО: нет web/node_modules (npm ci в web/)"
fi
echo "ВСЕ ПРОВЕРКИ ПРОЙДЕНЫ"
