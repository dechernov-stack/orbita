#!/usr/bin/env python3
"""Сторож слов следующего шага (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть А).

Данные — `core/v2/api/src/main/resources/orbita/api/next-steps.json`: по
проверке условия сцены или точки — что сделать, зачем, что получится, каким
способом. Сервер (`NextStep.kt`) шаг выбирает, слова берёт отсюда.

Правила:
- у каждого условия выхода сцен обоих шаблонов фазы (Pre-A и Phase A) и у
  каждого собственного критерия точки без сцены-источника есть слова —
  иначе отказ (репетиция 28.12, Н2: без слов шаг был голым заголовком);
- условие сцены-экземпляра (`{node}` в коде проверки) ищется по имени
  проверки без аргументов: у каждого узла код свой, слова общие — так же
  ищет и сервер;
- способы — только из перечня `ways`; способам «предложения» и «прочитать»
  нужны виды сущностей (`kinds`), и эти виды открывает хоть одна сцена;
- в текстах только известные метки подстановки.

Самопроверка: выдуманная проверка без слов ловится.
"""
import json
import pathlib
import re
import sys

КОРЕНЬ = pathlib.Path(__file__).resolve().parent.parent.parent
СЛОВА = КОРЕНЬ / "core/v2/api/src/main/resources/orbita/api/next-steps.json"
ШАБЛОНЫ = [
    КОРЕНЬ / "docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PRE-A-NASA.json",
    КОРЕНЬ / "docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PHASE-A-NASA.json",
]
МЕТКИ = {"noun", "n", "material", "manual", "gate", "text"}
НУЖНЫ_ВИДЫ = {"proposals", "read"}
ПОЛЯ = ("manual", "why", "result", "noun")


def ключ(код: str) -> str:
    """Ключ слов: условие экземпляра (`{node}`) — по имени проверки без аргументов."""
    return код.split(":", 1)[0] if "{node}" in код else код


def проверить(слова: dict, шаблоны: list[dict]) -> list[str]:
    ошибки = []
    способы = set(слова.get("ways", {}))
    открывают = {вид for ш in шаблоны for с in ш["scenes"] for вид in с.get("opens_kinds", [])}
    все = {у["check"] for ш in шаблоны for с in ш["scenes"] for у in с.get("exit", [])}
    все |= {к["check"] for ш in шаблоны for т in ш.get("points", [])
            for к in т.get("criteria", []) if not к.get("source_scene")}
    проверки = слова.get("checks", {})
    for код in sorted(все):
        if ключ(код) not in проверки:
            ошибки.append(f"нет слов для условия: {код}")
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
    return ошибки


def main() -> int:
    слова = json.loads(СЛОВА.read_text(encoding="utf-8"))
    шаблоны = [json.loads(п.read_text(encoding="utf-8")) for п in ШАБЛОНЫ]

    # Самопроверка: выдуманное условие без слов — и простое, и экземпляра — обязано упасть.
    for выдумка in ("выдумано_для_самопроверки", "выдумано_узла:{node}:1"):
        подделка = json.loads(json.dumps(шаблоны))
        подделка[-1]["scenes"][-1].setdefault("exit", []).append({"check": выдумка, "title": "—"})
        if not any(выдумка in о for о in проверить(слова, подделка)):
            print(f"сторож слов шага: самопроверка не поймала условие без слов «{выдумка}»")
            return 1

    ошибки = проверить(слова, шаблоны)
    for о in ошибки:
        print("  ✗", о)
    print(f"слова следующего шага: проверок {len(слова.get('checks', {}))}, ошибок {len(ошибки)}")
    return 1 if ошибки else 0


if __name__ == "__main__":
    sys.exit(main())
