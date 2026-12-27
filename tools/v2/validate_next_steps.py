#!/usr/bin/env python3
"""Сторож слов следующего шага (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть А).

Данные — `core/v2/api/src/main/resources/orbita/api/next-steps.json`: по
проверке условия сцены или точки — что сделать, зачем, что получится, каким
способом. Сервер (`NextStep.kt`) шаг выбирает, слова берёт отсюда.

Правила:
- у каждого условия выхода сцен пилота (Pre-A, сцены 1–4) и у собственных
  критериев точки пилота (внутренний обзор) без сцены-источника есть
  слова — иначе отказ;
- у остальных условий слов пока может не быть: сервер покажет заголовок
  условия и способ «вручную»; их число печатается как долг;
- способы — только из перечня `ways`; способам «предложения» и «прочитать»
  нужны виды сущностей (`kinds`), и эти виды открывает хоть одна сцена;
- в текстах только известные метки подстановки.

Самопроверка: выдуманная проверка пилота без слов ловится.
"""
import json
import pathlib
import re
import sys

КОРЕНЬ = pathlib.Path(__file__).resolve().parent.parent.parent
СЛОВА = КОРЕНЬ / "core/v2/api/src/main/resources/orbita/api/next-steps.json"
ШАБЛОН = КОРЕНЬ / "docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PRE-A-NASA.json"
ПИЛОТ = {"1", "2", "3", "4"}
ТОЧКИ_ПИЛОТА = {"internal_review"}
МЕТКИ = {"noun", "n", "material", "manual", "gate", "text"}
НУЖНЫ_ВИДЫ = {"proposals", "read"}
ПОЛЯ = ("manual", "why", "result", "noun")


def проверить(слова: dict, шаблон: dict) -> tuple[list[str], list[str]]:
    ошибки, долг = [], []
    способы = set(слова.get("ways", {}))
    открывают = {вид for с in шаблон["scenes"] for вид in с.get("opens_kinds", [])}
    обязательные = {у["check"] for с in шаблон["scenes"] if с["key"] in ПИЛОТ for у in с.get("exit", [])}
    обязательные |= {к["check"] for т in шаблон.get("points", []) if т["key"] in ТОЧКИ_ПИЛОТА
                     for к in т.get("criteria", []) if not к.get("source_scene")}
    все = {у["check"] for с in шаблон["scenes"] for у in с.get("exit", [])}
    все |= {к["check"] for т in шаблон.get("points", []) for к in т.get("criteria", []) if not к.get("source_scene")}
    проверки = слова.get("checks", {})
    for код in sorted(обязательные - set(проверки)):
        ошибки.append(f"нет слов для условия пилота или критерия точки: {код}")
    for код in sorted(все - обязательные - set(проверки)):
        долг.append(код)
    for код, д in проверки.items():
        for поле in ПОЛЯ:
            if not str(д.get(поле, "")).strip():
                ошибки.append(f"{код}: пустое поле {поле}")
        for способ in д.get("ways", []):
            if способ not in способы:
                ошибки.append(f"{код}: неизвестный способ {способ}")
        if НУЖНЫ_ВИДЫ & set(д.get("ways", [])) and not д.get("kinds"):
            ошибки.append(f"{код}: способам {sorted(НУЖНЫ_ВИДЫ)} нужны виды kinds")
        for вид in д.get("kinds", []):
            if вид not in открывают:
                ошибки.append(f"{код}: вид {вид} не открывает ни одна сцена шаблона")
    тексты = [в.get("do", "") for в in слова.get("ways", {}).values()]
    тексты += [д.get(п, "") for д in проверки.values() for п in ПОЛЯ]
    for текст in тексты:
        for метка in re.findall(r"\{([a-z_]+)}", текст):
            if метка not in МЕТКИ:
                ошибки.append(f"неизвестная метка {{{метка}}} в «{текст}»")
    return ошибки, долг


def main() -> int:
    слова = json.loads(СЛОВА.read_text(encoding="utf-8"))
    шаблон = json.loads(ШАБЛОН.read_text(encoding="utf-8"))

    # Самопроверка: сцена пилота с выдуманным условием без слов обязана упасть.
    подделка = json.loads(json.dumps(шаблон))
    подделка["scenes"][0].setdefault("exit", []).append({"check": "выдумано_для_самопроверки", "title": "—"})
    if not any("выдумано_для_самопроверки" in о for о in проверить(слова, подделка)[0]):
        print("сторож слов шага: самопроверка не поймала условие без слов")
        return 1

    ошибки, долг = проверить(слова, шаблон)
    for о in ошибки:
        print("  ✗", о)
    print(f"слова следующего шага: проверок {len(слова.get('checks', {}))}, ошибок {len(ошибки)}, "
          f"условий без слов вне пилота {len(долг)}")
    return 1 if ошибки else 0


if __name__ == "__main__":
    sys.exit(main())
