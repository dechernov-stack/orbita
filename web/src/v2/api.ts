// Клиент API v2. Все решения принимает сервер: здесь только вызовы и типы.
// Ни одного вычисления состояния — состояние сцен считает движок.

export type SceneState = 'locked' | 'open' | 'done'

/** Условие сцены: заголовок для человека, состояние и причина отказа. */
export interface Condition {
  title: string
  check: string
  passed: boolean
  why: string | null
  /** Блокирующее держит точку; остальное — помета. */
  blocking?: boolean
  /** У критерия точки — сцена, чей выход он читает (`source_scene` шаблона): её точка и «держит». */
  source_scene?: string
}

/** Выход мероприятия: артефакт со счётчиком из данных. */
export interface ActivityOutput {
  what: string
  kind: string
  min: number
  count: number
  /** Сцена, где артефакт рождается у нас, если это не текущая. */
  produced_in: string | null
  satisfied: boolean
}

export type ActivityState = 'not_started' | 'available' | 'in_progress' | 'done' | 'blocked'

/** Мероприятие — единица работы: цель, входы, выходы, поверхность. */
export interface Activity {
  code: string
  name: string
  goal: string
  role: string
  track: string
  method_group: string
  surface: string
  state: ActivityState
  inputs: string[]
  outputs: ActivityOutput[]
  blocked_by: string[]
  /** Что откроет эта работа: коды мероприятий и сцены — считает сервер. */
  opens: string[]
}

/** Дорожка схемы фазы: сцены либо мероприятия метода. */
export interface Lane {
  key: string
  title: string
  of: string
  activities: Activity[]
}

export interface Scene {
  key: string
  title: string
  order: number
  role: string
  question: string
  state: SceneState
  /** Чего не хватает — словами, с именами объектов. */
  blockers: string[]
  /** Условия входа и выхода целиком: панель показывает и ✓, и ☐. */
  entry: Condition[]
  exit: Condition[]
  /** Шип G: связи сцен с обоснованием (FS · SS · FF · INPUT); экземпляр сцены на узел состава. */
  depends?: { on: string; type: string; why: string }[]
  instance_of?: string | null
  node?: string | null
  /** Точка, к которой ведёт сцена (шаблон фазы): карточка узла считается к ней. */
  gate?: string | null
  /** Дорожка сцены (шаблон фазы): проектирование · управление — полосы карты фазы. */
  track?: string | null
  /** Что сцена даёт — для нити потока. */
  output: string
  /** Кто ждёт эту сцену: сцены и точки. */
  awaited_by: string[]
  /** Входные потоки процесса ЖЦ — данными полки. */
  input_flows: string[]
  /** Окно плана работ фазы; нет — «план не задан». */
  window?: { start: string; end: string }
  /** План не утверждён: окно по умолчанию, посчитанное сервером из шаблона и дат точек (карта — штриховкой). */
  default_window?: { start: string; end: string }
  /** Мероприятия сцены: единицы работы метода. */
  activities: Activity[]
}

/** Замечание обзора (RFA/RID) с возвратом в сцену — событие движка. */
export interface Finding {
  code: string
  text: string
  scene: string
  gate: string
  status: string
  author: string
  kind: string
  question: string | null
  closed_by: string | null
}

/** Контрольная позиция экспертизы: код зрелости и наша проверка. */
export interface Position {
  artifact: string
  maturity: string
  our_ref: string | null
  check: string | null
  /** null — не сопоставлена, не проверяется. */
  passed: boolean | null
  why: string | null
  blocking: boolean
  /** Коды зрелости по всем точкам — у строки матрицы комплекта. */
  codes?: Record<string, string>
}

export interface Expertise {
  goal: string
  source: string | null
  questions: string[]
  results: string[]
  main_outcome: string[]
  positions: Position[]
}

export interface Decision {
  by: string
  at: string
  outcome: string
  note: string | null
}

export interface Gate {
  key: string
  title: string
  order: number
  planned_date: string | null
  passed: boolean
  blocking: string[]
  /** Роль, которая решает по точке. */
  role: string
  opens_phase: string | null
  checklist_of: string | null
  legend_note: string | null
  criteria: Condition[]
  expertise?: Expertise
  findings: Finding[]
  decision?: Decision
  matrix: Position[]
  /** Вердикты по позициям экспертизы точки (условие A12): артефакт → вердикт. */
  positions?: Record<string, { verdict: string; note?: string; by?: string; at?: string }>
}

export interface PointsView {
  project: string
  phase: string
  current_scene: string | null
  items: Gate[]
}

export interface Phase {
  project: string
  standard: string
  phase: string
  /** Фаза шаблона сцен: отличается от phase, когда фаза завершена и следующей
   *  шаблона нет (Phase B после KDP-B) — карта показывает «завершена» (§0.4). */
  template_phase?: string
  current_scene: string | null
  scenes: Scene[]
  gates: Gate[]
  /** Дорожки схемы фазы: проектирование · моделирование · управление. */
  lanes: Lane[]
}

/** Задание — адресованный разрыв сцены, а не отдельная сущность. */
export interface TaskRow {
  scene: string
  scene_title: string
  role: string
  what: string
  /** Сцена ещё закрыта: работать нельзя, ждём предыдущую. */
  waiting: boolean
}

/** Факт — атом знания с якорем и меткой достоверности. */
export interface FactRow {
  id: string
  /** Код записи (F-0168): им факт называют противоречия — по нему экран ходит к строке. */
  code?: string
  subject: string
  predicate: string
  value: string
  unit: string | null
  anchor: string | null
  /** И — наш документ · В — внешний, проверенный на дату · П — допущение. */
  mark: 'И' | 'В' | 'П'
  material: string
  /** Заведён инженером руками, а не разбором источника. */
  manual?: boolean
}

export interface PlanAction {
  kind: string
  title: string
  /** Что появится в модели — словами, до нажатия. */
  effect: string
}

export interface IntakeResult {
  task: string
  material: string
  intent: string
  note: string
  facts: FactRow[]
  plan: PlanAction[]
}

export interface CoverageNeed {
  code: string
  statement: string
  owner: string | null
  covered: boolean
  gap: string | null
  goals: string[]
  services: string[]
  /** Чем нужда закрывается по истине: service · constraint · programme · requirement. */
  expected: string | null
  /** Помета «сервис не нужен», когда нужда закрывается не им. */
  note: string | null
}

/** Применимость (шип 4 §5): чужая нужда × наши сервисы → вердикт; всё посчитано сервером. */
export interface ExternalFactView {
  code: string
  subject: string
  predicate: string
  value: string
  quote: string | null
  anchor: string | null
  material: string | null
  material_name: string | null
  role: string | null
}

export interface CharterBoundary { material: string; anchor: string; text: string }

export interface OpportunityRow {
  code: string
  status: 'proposed' | 'accepted' | 'rejected' | string
  verdict: 'covered' | 'partial' | 'not_our_profile' | 'needs_work' | string
  verdict_word: string
  proposal: string | null
  proposal_word: string | null
  missing: string | null
  rationale: string | null
  owner: string | null
  external_item: string
  scale: string | null
  confidence: number | null
  external?: ExternalFactView
  our_services: string[]
  our_service_names: string[]
  /** У «не наш профиль»: блок устава «чего мы не строим», на который вердикт опирается. */
  charter_boundary?: CharterBoundary
}

export interface ExternalTargetRow {
  code: string
  owner: string
  statement: string
  quote: string | null
  anchor: string | null
  material: string | null
  material_name: string | null
  disposition: string
  /** Цели проекта, стоящие на этой чужой цели, — внешние обоснования. */
  grounds: string[]
}

export interface ApplicabilityMatrix {
  project: string
  note: string
  rows: OpportunityRow[]
  by_verdict: Record<string, number>
  external_targets: ExternalTargetRow[]
  charter_boundaries: CharterBoundary[]
}

/** Срез картины для внешнего контура. */
export interface PictureTask { key: string; title: string; areas: number[]; traces: number[] }

export interface CoverageMatrix {
  total: number
  covered: number
  summary: string
  needs: CoverageNeed[]
  stakeholders_without_needs: string[]
  /** Сколько нужд закрывается не сервисом — и чем именно. */
  other_coverage: Record<string, number>
}

/** Помета линта: правило, что не так и почему это важно. */
export interface LintNote {
  rule: string
  what: string
  why: string
}

/** Строка реестра требований: шесть колонок наружу, остальное — в карточке. */
export interface RequirementRow {
  id: string
  code: string
  level: string
  title: string
  statement: string
  category: string
  ears: string
  carrier: string | null
  carrier_kind: string | null
  measure: string | null
  verification_method: string | null
  /** Приоритет и критерий приёмки: их спрашивает базирование, правит карточка. */
  priority: string | null
  acceptance_criteria: string | null
  status: string
  version: number
  template_ref: string | null
  applicability: string | null
  /** Версия выше зафиксированной снимком — «изменено после утверждения». */
  after_baseline_changed: boolean
  sources: string[]
  notes: LintNote[]
  /** Пометы линта, принятые как есть (истина `lint_acknowledged`): маркером не горят. */
  lint_acknowledged?: { rule?: string; by?: string; at?: string; note?: string }[]
}

/** Карточка требования по эталону (З-14): источники с якорем и цитатой, основание, связи, история. */
export interface RequirementCard {
  code: string
  version: number
  status: string
  level: string
  category: string
  priority: string
  ears_pattern: string
  verification_method: string
  verification_tbd: boolean
  acceptance_criteria: string
  rationale: string
  carrier: string
  normative_basis: { normative_document?: string; clause?: string } | null
  sources: { kind: string; ref: string; anchor: string; text: string; quote: string }[]
  lint_acknowledged: { rule?: string; by?: string; at?: string; note?: string }[]
  /** Документы, чьи запросы читают требования: что заденет правка. */
  documents: string[]
  history: { version: number; author: string; at: string; status: string }[]
}

/**
 * Истина схем о виде — для экрана (19.09).
 *
 * Ни имён полей, ни русских значений перечислений у клиента своих нет: label
 * и enum_labels приходят отсюда. Значение без метки на экране — сторож.
 */
export interface KindSpec {
  code: string
  title: string
  status_model: string
  fields: string[]
  required: string[]
  measures: string[]
  labels: Record<string, string>
  required_at: Record<string, string>
  enums: Record<string, string[]>
  enum_labels: Record<string, Record<string, string>>
  /** Примечание поля словами истины: «обязателен для performance» у показателя. */
  notes: Record<string, string>
  /** Примечания для показа: коды полей и значений — словами истины (ответ владельца 26.09). */
  note_words?: Record<string, string>
  /** Операторы величины: код записи → знак для экрана («>=» → «≥»). */
  measure_ops: Record<string, string>
  /** Виджет поля карточки объекта (`field_rules.widgets`): measure · enum · ref · refs · text · str · list · number · bool · date · table · object · computed. */
  widgets?: Record<string, string>
  /** Виды, на которые ссылается поле-ссылка: пикер ищет по их кодам и именам. */
  ref_kinds?: Record<string, string[]>
}

/** Версия записи в истории карточки: кто, когда, какие поля изменились. */
export interface EntityVersion {
  version: number
  status: string
  author: string
  at: string
  changed: string[]
}

/** Связь записи (общий маршрут связей): куда ведёт, с каким обоснованием. */
export interface LinkRow {
  id: string
  type: string
  /** from — связь идёт ОТ этой записи; to — К ней. */
  direction: 'from' | 'to'
  other: string
  other_kind: string
  other_title: string
  rationale: string | null
  subtype: string | null
}

/** Выход прогона модели по истине: ключ и величина с единицей. */
export interface RunOutput {
  key: string
  measure: { value: number; unit: string }
}

/** Единица справочника: что пишется в запись и как её читать человеку. */
export interface UnitRow {
  code: string
  label: string
}

/** Помеха базированию: объект, правило и что именно не так. */
export interface Blocker {
  code: string
  rule: string
  what: string
}

export interface BaselineItem {
  ref: string
  code: string
  kind: string
  version: number
  firmness: 'firm' | 'conditional'
  conditional_on: string | null
  why: string | null
}

export interface BaselineRow {
  name: string
  kind: string
  gate: string
  by: string
  at: string
  firm: number
  items: BaselineItem[]
  /**
   * Автоотчёт верификации после базирования: документ зафиксирован — самое
   * время спросить, сходится ли он с полем. Нет вовсе — поле знаний v2 на
   * проекте выключено, и базирование не приросло ни одной записью.
   */
  verification?: VerificationReport
}

export interface SuspectRow {
  link: string
  type: string
  from: string
  to: string
  why: string
}

export interface ComponentRow {
  id: string
  code: string
  name: string
  level: number
  nature: 'node' | 'behaviour'
  kind: string
  parent: string | null
  external: boolean
  version: number
}

export interface FacetLine {
  what: string
  ref: string | null
}

/** Грань карточки компонента; пустая говорит, чего ждут и к какой точке. */
export interface Facet {
  key: string
  title: string
  required_to: string | null
  expected: string | null
  lines: FacetLine[]
}

export interface ComponentCard {
  code: string
  name: string
  nature: string
  level: number
  gate: string
  facets: Facet[]
  gaps: { facet: string; gate: string; what: string }[]
}

export interface ArchLayer {
  key: string
  title: string
  lines: FacetLine[]
}

/**
 * Стык (истина `interface`): сторона a — узел состава кодом; сторона b — узел
 * либо внешняя система именем (истина 24.09: `external{name*, owner?}`).
 */
export interface InterfaceRow {
  code: string
  name: string
  type: string
  a: string
  b: string
  /** Сторона b — внешняя система: `b` тогда имя, `b_owner` — код стороны-владельца. */
  b_external: boolean
  b_owner: string
  direction: string
  requirement_classes: string[]
}

/** Запись бюджета (истина `budget`): вид величины, корень свёртки, политика резервов. */
export interface BudgetRow {
  code: string
  id: string
  kind: string
  root: string
  reserve_policy: string
}

/** Базовый вариант построения: выбор с обоснованием и отклонёнными. */
export interface ConceptRow {
  code: string
  variant: string
  rationale: string
  decided_by: string
  at: string
  rejected: { variant: string; reason: string }[]
  /** Отказы от объёма: §9 отчёта о концепции миссии читает их. */
  descopes: { text: string; impact: string }[]
}

export interface TechnologyRow {
  code: string
  name: string
  component: string | null
  trl_current: number
  trl_required: number
  required_by: string
  fallback: string | null
}

export interface MaturationRow {
  technology: string
  component: string | null
  trl_current: number
  trl_required: number
  required_by: string
  package: string | null
  milestone: string | null
  fallback: string | null
  words: string
}

export interface RiskRow {
  code: string
  statement: string
  category: string
  probability: number
  impact: number
  level: number
  strategy: string
  owner: string
  due_point: string
  /** Дата срока-точки: по ней точка фазы считает, держит ли её риск. */
  due_date: string
  /** open · closed — статусная модель вида по истине. */
  status: string
  measures: string
  /** Условие · событие · последствие (`cec` истины). */
  condition: string
  event: string
  consequence: string
  /** Узлы и сцены — кодами. */
  refs: string[]
  resolution: string
  closed_by: string
  closed_at: string
  reopen_reason: string
  version: number
  /** Точки фазы, которые этот открытый риск держит (срок не позже даты точки). */
  holds: string[]
}

/**
 * Оценка засорения (ОСЗ): ДВА случая на один вариант — штатный увод и
 * пассивный сход при отказе ДУ. Вердикты считает сервер по порогам норматива
 * с полки (`limit{key,op,value}`), а не принимает на слово.
 */
export interface OdaRow {
  code: string
  variant: string
  active_lifetime_years: number
  passive_lifetime_years: number
  deorbit_dv: string
  normative_active: string
  normative_passive: string
  compliant_active: boolean
  compliant_passive: boolean
  atmosphere_model: string
  ballistic_coefficient: string
}

/** Запись модели: чем считаем, на чём и когда считали в последний раз. */
export interface ModelRow {
  code: string
  name: string
  question: string
  required_to: string
  tool: string
  verification: string
  interface: string
  inputs: string[]
  /** Чего модели не хватает, чтобы считать: разрыв, а не ноль. */
  gaps: string[]
  last_run?: {
    code: string
    at: string
    by: string
    /** Считано прокси-моделью: число правдоподобно, но не измерено. */
    proxy: boolean
    /** Выходы прогона словами: ключ → «78 кг». */
    outputs?: Record<string, string>
    /** Входы, изменившиеся ПОСЛЕ прогона: результат устарел. */
    stale_inputs: string[]
  }
}

/** Строка свёртки: вклад узла с его зрелостью и резервом класса. */
export interface BudgetLine {
  component: string
  value: number
  unit: string
  maturity: string
  class_reserve: number
  origin: string
}

/**
 * Свёртка величины к точке: сумма, сумма с резервом класса и она же с
 * системным запасом. Два резерва — не украшение: резерв класса ставится
 * ПО ЗРЕЛОСТИ каждой строки, системный запас — один на свёртку.
 */
/**
 * Сверка свёртки с числовой границей ограничения проекта (рамка Р).
 *
 * Решает `actual` — сумма С СИСТЕМНЫМ РЕЗЕРВОМ ступени: резерв и есть
 * ожидаемый рост, и рамка обязана выдерживать его сейчас. Число по
 * классам печатается тоже — по нему видно, упирается ли изделие в рамку
 * уже сегодня.
 */
export interface FrameCheck {
  constraint: string
  statement: string
  op: string
  limit: number
  unit: string
  with_class_reserve: number
  within_by_class: boolean
  actual: number
  within: boolean
  /** Насколько превышена рамка; 0 — превышения нет. */
  excess: number
  gate: string
  system_margin_percent: number
  /** Обязательный вывод: «с системным 20 % — 122.8 кг, превышение 22.8 кг». */
  words: string
}

export interface Budget {
  kind: string
  gate: string
  sum: number
  unit: string
  with_class_reserve: number
  system_margin_percent: number
  with_system_margin: number
  note: string
  lines: BudgetLine[]
  frame: FrameCheck[]
}

/** Показатель варианта: значение против порога, без балла. */
export interface VariantMetric {
  key: string
  title: string
  value: number
  unit: string
  threshold: string
  worse_if: string
  passed: boolean
  group: string
}

export interface VariantRow {
  code: string
  name: string
  /** Чем отклонён: пустое — вариант в рассмотрении. */
  rejected_by: string
  /** На фронте Парето: никакой другой вариант не лучше по всем показателям. */
  pareto: boolean
  metrics: VariantMetric[]
}

export interface ImpactNode {
  id: string
  code: string
  kind: string
  title: string
  depth: number
}

export interface ImpactEdge {
  from: string
  to: string
  type: string
  why: string
}

export interface ImpactGraph {
  root: string
  summary: string
  nodes: ImpactNode[]
  edges: ImpactEdge[]
}

/** Строка окна взятия WBS: пакет полки и что с ним. */
export interface WbsOffer {
  code: string
  name: string
  cross_cutting: boolean
  nodes: string[]
  missing_nodes: string[]
  recommended: boolean
  taken: boolean
  why: string
}

export interface WbsRow {
  code: string
  name: string
  parent: string | null
  cross_cutting: boolean
  pbs_refs: string[]
  estimate?: { min: number; max: number; unit: string; method: string; assumptions: string; date: string }
  gaps: string[]
}

export interface ParameterRow {
  key: string
  name: string
  target: string
  origin: string
  maturity_class: string
  reserve_percent: number
  uncertainty: number
  required_to: string
  version: number
  measure: unknown
}

/** Машина режимов узла: состояния и переходы между ними (истина `state_machine`). */
export interface ModeMachineRow {
  code: string
  owner: string
  initial: string
  states: { code: string; name: string; kind?: string }[]
  transitions: { from: string; to: string; trigger?: Record<string, string> }[]
}

/** Операционный сценарий: шаги с участниками (истина `functional_chain`). */
export interface ScenarioRow {
  code: string
  name: string
  steps: { what: string; actor: string; component?: string }[]
}

/** Сценарий предложением (шип 1, п. 1.7): участники разрешены в узлы, стороны, внешние системы. */
export interface ProposedScenario {
  id: string
  name: string
  /** nominal · off_nominal · alarm */
  mode: string
  services: string[]
  reason: string
  exists: boolean
  accepted: boolean
  unresolved: string[]
  steps: { participant: string; kind: 'node' | 'side' | 'external' | 'unresolved'; ref: string | null; what: string }[]
}

export interface ScenarioProposal {
  run: string
  status: string
  cached: boolean
  note: string
  accepted: number
  scenarios: ProposedScenario[]
  refused: string[]
}

/** Находка базы знаний: блок документа · термин · пункт норматива · факт — с отрывком и оценками. */
export interface SearchHit {
  kind: string
  kind_word: string
  ref: string
  title: string
  snippet: string
  score: number
  lexical: number
  semantic?: number
  area: string
  filters: Record<string, string>
}

/** Термин словаря (истина `glossary_term`): каноническое имя, синонимы, класс, определение. */
export interface GlossaryTerm {
  id?: string
  code: string
  term_ru: string
  term_en?: string
  synonyms?: string[]
  class: string
  class_word?: string
  definition: string
  difference?: string
  not_to_confuse?: string
  source?: string
  used_in?: string[]
  object_code?: string
  quote?: string
  fact?: string
  notes?: string
  status: string
  area: 'library' | 'project'
}

export interface EntityRow {
  id: string
  code: string
  status: string
  /** Шапка карточки объекта: «версия N · кто · когда». */
  version?: number
  author?: string
  updated_at?: string
  /** Канал провенанса: shelf — типовое с полки библиотеки, иначе своё. */
  channel?: string
  /** Документ и якорь, из которых запись пришла, если пришла из документа. */
  source?: string
  anchor?: string
  doc: Record<string, unknown>
  owned_by?: string[]
  covered_by?: string[]
}

/** Тело отказа сервера: причина словами, что делать и что не закрыто. */
export interface RefusalBody {
  error?: string
  what_to_do?: string
  /** Имя незакрытой обязательной связи: «owns→stakeholder». */
  missing?: string
  proposals?: string[]
  run?: string
}

/**
 * Отказ сервера как есть. `message` прежний — причина словами; рядом едут код
 * ответа и тело, чтобы экран показал «что делать» и имя незакрытой связи, не
 * выдумывая их сам.
 */
export class ServerRefusal extends Error {
  readonly status: number
  readonly body: RefusalBody

  constructor(message: string, status: number, body: RefusalBody = {}) {
    super(message)
    this.name = 'ServerRefusal'
    this.status = status
    this.body = body
  }
}

/**
 * Подтверждение дорогого вызова ИИ — своим окном (нативные диалоги запрещены,
 * tools/validate_no_native_dialogs.py). Окно ставит оболочка экрана; без него
 * отказ 409 показывается словами сервера, как любой отказ.
 */
let подтверждениеБюджета: ((слова: string) => Promise<boolean>) | null = null
export function задатьПодтверждениеБюджета(спросить: ((слова: string) => Promise<boolean>) | null) {
  подтверждениеБюджета = спросить
}

/** Один HTTP-вход для всех модулей экранов: шип 2 держит вызовы экрана в его модуле, не здесь. */
export async function вызов<T>(путь: string, настройки?: RequestInit, повтор = true): Promise<T> {
  const ответ = await fetch(`/api/v2${путь}`, {
    headers: { 'Content-Type': 'application/json' },
    ...настройки,
  })
  const текст = await ответ.text()
  // Сервер потерял и восстановил соединение с базой посреди запроса с
  // телом (503 с `retry`): сам он тело повторить не вправе — тело есть
  // только здесь. Один повтор, дальше — отказ словами сервера.
  if (ответ.status === 503 && повтор && /"retry"\s*:\s*true/.test(текст)) {
    return вызов<T>(путь, настройки, false)
  }
  // Бюджет вызовов ИИ (часть Б): после 80 % лимита дорогой вызов идёт только
  // с явного «да». Слова и оценку пишет сервер; согласие — флагом этого же
  // запроса, повтор один.
  if (ответ.status === 409 && повтор && /"budget_confirm"\s*:\s*true/.test(текст)) {
    let слова = текст
    try { слова = (JSON.parse(текст) as RefusalBody).error ?? текст } catch { /* как есть */ }
    if (подтверждениеБюджета && await подтверждениеБюджета(слова)) {
      const знак = путь.includes('?') ? '&' : '?'
      return вызов<T>(`${путь}${знак}budget_confirmed=1`, настройки, false)
    }
  }
  if (!ответ.ok) {
    // Отказ сервера — не «что-то пошло не так»: причина приходит словами
    // и показывается инженеру как есть.
    let причина = текст
    let тело: RefusalBody = {}
    try {
      // Тело JSON, но не объект («null», строка, число), — это не отказ
      // словами: такой ответ показывается как есть, а `body` остаётся пустым.
      const разобрано: unknown = JSON.parse(текст)
      if (разобрано !== null && typeof разобрано === 'object') тело = разобрано as RefusalBody
      причина = тело.error ?? текст
    } catch {
      /* тело не JSON — покажем как есть */
    }
    // Рядом с причиной сервер кладёт «что делать» и имя незакрытой
    // обязательной связи (422 сверки: missing=owns→stakeholder). Экран обязан
    // показать их словами сервера — поэтому тело отказа доезжает целиком, а
    // не одной строкой.
    throw new ServerRefusal(причина, ответ.status, тело)
  }
  return текст ? (JSON.parse(текст) as T) : ({} as T)
}

/** Строка портфеля: проект, который можно открыть заново. */
export interface ProjectRow {
  code: string
  name: string
  standard: string
  lead: string
  phase: string
  /** Песочница (ADR-072): прогонный проект; шапка ставит метку «Песочница». */
  sandbox?: boolean
}

/** Паспорт проекта (З-25): то, что печать FAD §2 и FA §1 читает из документа проекта. */
export interface Passport {
  code: string
  version: number
  updated_at: string
  updated_by: string
  name: string
  mission_class: string
  manager: string
  standard: string
  phase_current: string
  phase_template: string
  /** Песочница (ADR-072): показывается меткой, правке не подлежит. */
  sandbox?: boolean
  /** Метки полей — из истины схем, кодов полей на экране нет. */
  labels: Record<string, string>
  standards: { code: string; label: string }[]
  mission_classes: { code: string; name: string }[]
  gates: { key: string; title: string; planned_date: string; passed: boolean }[]
}

/** Элемент раздела документа: запрос уже посчитан сервером. */
export interface DocElement {
  code: string
  kind: 'query' | 'statement' | 'entity_ref' | 'fact_ref' | 'table' | 'figure'
  title: string
  min_rows: number
  satisfied: boolean
  text?: string
  columns: string[]
  rows: string[][]
  supports: string[]
  waiting_scenes: string[]
  notes: string[]
  /** Вид записей, который читает запрос: по нему экран называет их место. */
  select: string
  /** Пустой перечень этого элемента закрывается тезисом раздела («их нет»). */
  empty_ok_with_statement?: boolean
}

export interface DocSection {
  no: string
  title: string
  complete: boolean
  /** Ступень, к которой раздел обязан быть полным. */
  expected_by: string
  /** Ждёт ли раздел ТЕКУЩАЯ ступень: чего она не ждёт, то и не в счёте. */
  due_now: boolean
  /** Пустой перечень закрывается тезисом: «открытых вопросов нет» — ответ. */
  empty_ok_with_statement: boolean
  scenes: string[]
  waiting: string[]
  elements: DocElement[]
}

/**
 * Связный текст раздела, написанный живой моделью из его же элементов.
 *
 * Модель не источник сведений: она излагает то, что в разделе уже есть.
 * Текст принимается ЦЕЛИКОМ либо отклоняется с причинами — полупринятый
 * хуже отсутствующего, в нём не видно, где враньё.
 */
export interface RenderedSection {
  section: string
  title: string
  text: string
  model: string
  accepted: boolean
  /** Пусто — текст принят. Иначе текст ОТКЛОНЁН и причины названы. */
  refusals: string[]
  /** Сказано, но не отклонено: человек смотрит и решает сам. */
  notes: string[]
  /** Состояние рендеринга (истина `rendering`): черновик модели · с правками · принят. */
  status: 'draft' | 'reviewed' | 'accepted' | string
  /** Правки изложения человека поверх текста модели — с автором и датой. */
  patches: StylePatch[]
  reviewer: string | null
  accepted_at: string | null
  /** Кто и когда написал текст (провенанс рендеринга): «кто · когда · движок» у раздела. */
  author?: string | null
  at?: string | null
  /** Секунды вызова, которым текст написан, — из журнала ИИ (`ai_call.seconds`); нет — null. */
  seconds?: number | null
}

/** Правка изложения: что стояло, что стало, кто и когда (шип 4 §4). */
export interface StylePatch {
  section: string
  from: number
  to: number
  old: string
  new: string
  author: string
  at: string
}

/** Состояния рендеринга словами — ими подписан связный текст раздела. */
export const СЛОВО_РЕНДЕРИНГА: Record<string, string> = {
  draft: 'черновик модели',
  reviewed: 'с правками рецензента',
  accepted: 'принят',
}

/** Фоновое задание документа: связный текст либо печать (шип 4 §4, по образцу ADR-069). */
export interface DocumentJob {
  job: string
  document: string
  kind: 'write' | 'print' | string
  section: string | null
  status: 'running' | 'done' | 'failed' | string
  started_at: string
  elapsed_seconds: number
  /** Движок печати: typst · pdfbox; у связного текста пусто. */
  engine: string | null
  size: number
  error: string | null
  result?: RenderedSection
}

export interface DocView {
  code: string
  /** Шаблон документа: сцена фазы находит СВОЙ документ по нему, а не угадывает код. */
  template: string
  title: string
  standard: string
  complete: number
  total: number
  /** Ступень, к которой считана полнота: «3 из 5» без неё ничего не значит. */
  gate: string
  /** Разделов, которых эта ступень ещё НЕ ждёт: они не в счёте полноты. */
  not_due_yet: number
  /** Базовых линий: ноль — ворота зрелости F документ не пустят. */
  baselines: number
  baseline_name: string
  baseline_at: string
  /** Выпусков документа (записи истины `release`): колонка «Выпусков» комплекта. */
  releases?: number
  sections: DocSection[]
}

/**
 * Базовая линия документа: состояние, которым документ пошёл на точку.
 *
 * Линия неизменяема — перебазирование заводит новое имя; отметка (`tag`)
 * может не состояться, и тогда об этом сказано в `note`, а не умолчано.
 */
export interface DocBaseline {
  name: string
  document: string
  elements: number
  by: string
  at: string
  tag: string
  commit: string
  note: string
}

/** Куда попадает работа мероприятия: строка «в документ». */
export interface DocHint {
  document: string
  section: string
  section_title: string
  elements: number
  filled: number
}

/** Строка поля знаний: факт с якорем, меткой и решением человека. */
export interface FactRow {
  id: string
  kind?: string
  subject: string
  predicate: string
  value: string
  unit: string | null
  anchor: string | null
  mark: 'И' | 'В' | 'П'
  material: string
  topic?: string | null
  disposition?: string
  /** Ключ анкеты узла — факт-параметр из даташита. */
  param_key?: string | null
  /** Факты с тем же утверждением и иным значением: показаны оба. */
  conflicts?: string[]
  /** Допущение: владелец · точка подтверждения · способ проверки · цена ошибки. */
  assumption?: { owner: string; confirm_by: string; validation: string; impact_if_wrong: string } | null
  /** Источник получил новую версию, и блок факта изменился. */
  source_updated?: string | null
  manual?: boolean
  /**
   * Ранг доверия: наследуется от материала, у руки эксперта — expert. Пусто —
   * факт заведён до перестройки: выдуманный ранг хуже отсутствующего.
   */
  rank?: Authority | null
  /** Свидетельство: claimed · corroborated · measured · assumed; поднимает сверка. */
  evidence?: string | null
  /** Источник союзом: документ с якорем ЛИБО эксперт с учёткой, ролью и датой. */
  source?: FactSourceView | null
  /** Связи с другими фактами обоими концами: противоречие живёт между документами. */
  links?: FactLinkView[]
  /** Цитата блока документа (шип 5 §3.2): «откуда» раскрывает её на месте. */
  quote?: string | null
}

/** Оценка ТЗ против нужд проекта: строка на требование ТЗ. */
export interface AtomizeJob {
  job: string
  status: 'running' | 'done' | 'failed'
  material: string
  elapsed_seconds: number
  task?: string
  note?: string
  accepted: number
  refused: number
  refusals: string[]
  error?: string
}

export interface TorAssessment {
  lines: { fact: string; requirement: string; needs: string[]; verdict: string; note?: string }[]
  /** От нужды: вердикт и дыра словами (ответ владельца 09.09 п. 1). */
  needs?: { need: string; verdict: string; gap: string; requirements: string[] }[]
  /** Дыры ТЗ одним списком — их видно первыми. */
  gaps?: string[]
  uncovered_needs: string[]
  orphan_requirements: string[]
}

/**
 * План задания — предпросмотр до нажатия.
 *
 * Ранг материала здесь не украшение (остановка ПМИ-6, 14.09): план собран ИЗ
 * материала, и пока источник не подтверждён, его строки пакетом не
 * принимаются. Признак ставит сервер, экран его только показывает — второго
 * правила о ранге в клиенте нет.
 */
export interface TaskPlan {
  task: string
  material: string
  /** Почему план такой — и что осталось непонятным. */
  note: string
  /** Ранг доверия материала; пусто — ранга у материала нет, и сервер его не выдумывает. */
  rank?: Authority
  /** Ранг словами — теми же, какими его называет сервер. */
  rank_word?: string
  /** Принимается ли план пакетом: ворота приёма стоят на сервере. */
  batch_accept?: boolean
  /** Отказ ворот словами — ровно тот, которым ответит приём на нажатие. */
  batch_refusal?: string
  actions: {
    index: number; target_kind: string; scene: string; title: string; preview: string; facts: string[]
  }[]
  assessment?: TorAssessment
}

/** Внешняя модель (ADR-048): элементы Capella либо fixture с баннером. */
export interface ExternalModelView {
  source: string
  model_id: string
  banner: string | null
  elements: { uuid: string; type: string; layer: string; name: string; parent_uuid: string | null }[]
  mapping: { uuid: string; component: string; name: string }[]
}

export interface MaterialRow {
  code: string
  name: string
  /** Режим разбора (mission_memo · tor · datasheet …), не доверие. */
  kind: string
  chars: number
  supersedes: string | null
  created_at?: string
  /** Ранг доверия — отдельное поле рядом с типом: доверие называет человек. */
  rank?: Authority | null
  /** Доли блоков (Д2а): ставит разбор, не инженер. */
  profile?: ContentProfile | null
  /** Роль документа: ею решается, что из него может образоваться. */
  role?: DocumentRole | null
  /** Резюме разбора (досье, шип 4 §3): 3–5 строк — о чём, что полезного, чего нет. */
  summary?: string | null
  /** Режим приёма документа: целиком · по разделам · выборочно · только в контекст · отклонён. */
  accept_mode?: AcceptMode | null
}

// --- Документ как источник — целиком (шип 4 §3, РЕШЕНИЕ-ДОКУМЕНТ-ПЕРВИЧЕН) ---

export type AcceptMode = 'whole' | 'sections' | 'selective' | 'context_only' | 'rejected'

/** Режимы приёма словами — ими подписаны кнопки досье. */
export const РЕЖИМЫ_ПРИЁМА: { code: AcceptMode; word: string; hint: string }[] = [
  { code: 'whole', word: 'весь документ', hint: 'исполнить все действия плана разбора, прошедшие ворота' },
  { code: 'sections', word: 'по разделам', hint: 'исполнить действия только из отмеченных разделов канона' },
  { code: 'context_only', word: 'только в контекст', hint: 'факты учтены, сущностей нет: документ идёт в промпты, но ничего не заводит' },
  { code: 'rejected', word: 'отклонить', hint: 'факты остаются в поле отклонёнными и в промпты не идут; нужна причина' },
]

export interface ParseRunView {
  code: string
  at: string
  prompt_version: string
  facts: number
  status: 'running' | 'done' | 'rolled_back' | 'superseded' | string
  rolled_back_by: string | null
}

export interface DossierEntity {
  code: string
  kind: string
  title: string
  /** Других оснований у сущности нет: откат документа снимет её. */
  only_basis: boolean
  scene: string | null
}

/** Досье документа: всё посчитано сервером, клиент только показывает. */
export interface Dossier {
  material: string
  name: string
  role: DocumentRole | null
  rank: Authority | null
  summary: string | null
  version: number
  chars: number
  blocks: number
  supersedes: string | null
  superseded_by: string | null
  created_at: string
  accept_mode: AcceptMode | null
  runs: ParseRunView[]
  facts_by_kind: Record<string, number>
  by_disposition: Record<string, number>
  unique: number
  confirms: number
  contradicts: number
  entities: DossierEntity[]
  entities_only_basis: number
  /** Считается сервером: сущностей + уникальных + подтверждений + противоречий. */
  usefulness: number
  usefulness_note: string | null
}

export interface BasisFact {
  code: string
  kind: string
  subject: string
  predicate: string
  value: string
  quote: string | null
  anchor: string | null
  material: string | null
  material_name: string | null
  role: DocumentRole | null
  rank: Authority | null
  mark: SourceMark
  disposition: string
  /** Основание снято откатом документа. */
  withdrawn: boolean
}

export interface BasisView {
  entity: string
  kind: string
  title: string
  facts: BasisFact[]
  notes: string[]
}

export interface RollbackReport {
  material: string
  facts: number
  runs: number
  entities_cancelled: string[]
  entities_kept: string[]
  note: string
}

export interface DocumentAcceptReport {
  material: string
  mode: AcceptMode
  facts: number
  created: string[]
  notes: string[]
  note: string
}

export interface TakeMaterialReport {
  material: string
  from: string
  facts: number
  links: number
  topics: number
  model_calls: number
  note: string
}

export interface GapItem {
  n: number
  what: string
  present: boolean
  anchor: string | null
  blocks: number
  scene: string
  measure: string
}

export interface GapMap {
  material: string
  present: number
  items: GapItem[]
  missing: number[]
  blocked_scenes: string[]
  note: string
}

/** Короткая карта пробелов — приходит ответом загрузки устава. */
export interface GapBrief { present: number; missing: number[]; blocked_scenes: string[]; note: string }

export interface BatchItem {
  name?: string
  text?: string
  filename?: string
  file_base64?: string
  rank?: Authority
  role?: DocumentRole
  intent?: string
}

export interface BatchStarted {
  documents: number
  codes: string[]
  items: { code: string; name: string; job?: string; job_status?: string; job_error?: string }[]
  refusals: string[]
  note: string
}

export interface BatchSummary {
  documents: number
  facts: number
  contradicts: number
  duplicate_sources: number
  done: number
  running: number
  failed: number
  note: string
  items: {
    code: string
    name: string
    role: DocumentRole | null
    rank: Authority | null
    facts: number
    contradicts: number
    duplicate_of: string | null
    job: string | null
    job_status: string
    job_error: string | null
    summary: string | null
    error?: string
  }[]
}

/** Предложение сцены из поля знаний: что появится, если принять. */
export interface Suggestion {
  index: number
  target_kind: string
  title: string
  preview: string
  facts: string[]
  payload: Record<string, string>
}

export interface SceneSuggestions {
  scene: string
  task: string | null
  summary: string
  indices: number[]
  actions: Suggestion[]
}

// --- Знания v2: ранг доверия, синтез, сверка, исследование, верификация ---
//
// Клиент здесь ничего не решает и ничего не считает: счётчики групп дифа,
// доля знаний, вердикты находок и «поле изменилось: N» приходят с сервера
// готовыми (tools/validate_web_no_math.py). Имена полей — те, которые
// действительно кладут SynthesisRoutes · ReconcileRoutes · ResearchRoutes ·
// VerifyRoutes · KindJson; выдуманных полей в этом блоке нет.

/** Ранг доверия источника: обязательный · экспертный · справочный · сомнительный. */
export type Authority = 'mandatory' | 'expert' | 'reference' | 'doubtful'

/** Метка достоверности: И — наш документ · В — внешний · П — допущение. */
export type SourceMark = 'И' | 'В' | 'П'

/**
 * Источник факта — ровно одна ветка союза (истина схем `fact.source`):
 * документ с якорем либо эксперт с учёткой, ролью и датой.
 */
export type FactSourceView =
  | { material: string; anchor: string }
  | { account: string; role: string; at: string }

/** Связь факта с фактом обоими концами; без причины связь случайна. */
export interface FactLinkView {
  type: string
  from: string
  to: string
  rationale: string
}

/** Профиль содержимого материала (Д2а): доли блоков ставит разбор, не инженер. */
export interface ContentProfile {
  statement: number
  params: number
  norms: number
  assessments: number
}

/** Вердикт предложения — группа дифа «поле → постановка». */
export type SynthesisVerdict = 'new' | 'augment' | 'contradict' | 'confirm'

/** Основание предложения: факт, его ранг и место в каноне либо эксперт. */
export interface ProposalBasis {
  fact: string
  material?: string
  anchor?: string
  rank?: Authority
  /** Ранг словами — ими он и называется человеку. */
  rank_word?: string
  mark?: SourceMark
  account?: string
  role?: string
  at?: string
}

/** Предложение постановки: что синтез предлагает сделать с полем. */
export interface FormationProposal {
  /** Код карточки: им предложение отмечается в дифе и уходит обратно в accept. */
  proposal: string
  concept: string
  verdict: SynthesisVerdict
  mark: SourceMark
  /** Принятое понятие, о котором вердикт; пусто только у «новое». */
  target_ref?: string
  /** ЧЕМ именно отличается от принятого — поле, а не «похоже». */
  diff_field?: string
  confidence?: number
  /** Подсказка рангов в противоречии словами; победителя не выбирает. */
  rank_hint?: string
  payload: Record<string, string>
  /** Незакрытые обязательные связи: с ними предложение сущностью не станет. */
  missing: string[]
  basis: ProposalBasis[]
  /** Решение человека по строке: rejected — отклонено, deferred — отложено; пусто — в работе. */
  decision?: string
  decision_by?: string
  decision_at?: string
  decision_reason?: string
}

/** Диф четырьмя группами: предложение лежит только в своей. */
export interface SynthesisDiff {
  new: FormationProposal[]
  augment: FormationProposal[]
  contradict: FormationProposal[]
  confirm: FormationProposal[]
}

export type SynthesisStatus = 'queued' | 'running' | 'done' | 'error'

/** Запуск синтеза: чем вызван, по какому срезу и что вышло. */
export interface SynthesisRun {
  id: string
  trigger: string
  status: SynthesisStatus
  slice_fingerprint: string
  /** Сколько элементов поля вошло в срез; «срез урезан: N из M» — в note. */
  slice_size: number
  ontology_version: string
  /** Ответ взят из журнала по отпечатку среза — живого вызова не было. */
  cached: boolean
  note: string
  error: string
  /** Счётчики групп считает сервер. */
  counts: Record<SynthesisVerdict, number>
  /** В списке запусков дифа нет: он раскрывается по одному запуску. */
  diff?: SynthesisDiff
}

/** Одна связь раздачи нужд: нужда → цель или сервис, с причиной модели. */
export interface DistributionLink {
  id: string
  need: string
  need_text: string
  target: string
  kind: 'goal' | 'service'
  target_text: string
  /** Класс покрывшего сервиса — достанется нужде без класса при приёме. */
  qos_class: string | null
  reason: string
  /** Связь уже есть в модели: второй раз не заводится. */
  exists: boolean
  /** Нужда покрыта, но класса не несёт: приём даст ей класс сервиса и без новой связи. */
  class_pending: boolean
  accepted: boolean
}

/** Запуск раздачи: связи предложениями; не раздано и отбито — поимённо. */
export interface DistributionRun {
  run: string
  status: string
  cached: boolean
  note: string
  links: DistributionLink[]
  unassigned: string[]
  refused: string[]
  accepted: number
}

export interface NoDistribution {
  run: ''
  note: string
}

export interface DistributionAccepted {
  run: string
  linked: number
  classes: number
  skipped: string[]
  note: string
}

/** Синтеза на проекте ещё не было: диф пуст и объяснён словами. */
export interface NoSynthesis {
  run: string
  note: string
}

/** Ответ дифа: запуск либо объяснение, почему его нет (различать по `id`). */
export type SynthesisDiffView = SynthesisRun | NoSynthesis

/** «Поле изменилось: N» — считает сервер. */
export interface FieldDrift {
  changed: number
  /** Запуск, с которым сравнивается поле; пусто — синтеза ещё не было. */
  since: string
  fingerprint: string
}

/** Итог принятия предложений: заведённое и то, что ждёт решения человека. */
export interface SynthesisAccepted {
  /** Запуск сверки, через который прошло принятие. */
  run: string
  /** Запуск синтеза, из которого взяты предложения. */
  from: string
  created: string[]
  links: string[]
  facts: string[]
  /** Узнанное принятое: слить · уточнить · оспорить решает человек в сверке. */
  pending: { proposal: string; verdict: string }[]
  accepted: number
  note: string
}

/** Понятие онтологии формирования: им экран объясняет, откуда взялось предложение. */
/** Истина СХЕМ о виде понятия: чем правку предложения и наполняет экран. */
export interface FormationKind {
  code: string
  title: string
  fields: string[]
  required: string[]
  measures: string[]
  fact_refs: string[]
  enums: Record<string, string[]>
  /**
   * Русские ЗНАЧЕНИЯ перечислений (истина 19.09, `enum_labels`): «enum → селект
   * русскими значениями». Значение без метки на экране — сторож.
   */
  enum_labels: Record<string, Record<string, string>>
  /** Русское имя поля: экран показывает только его, код поля — запрещён. */
  labels: Record<string, string>
  /**
   * Стадия обязательности: `accept` (при приёме) · `baseline` · `SRR` …
   * с суффиксом, кто заполняет: `system` · `default(x)` · `from_basis` ·
   * `auto` · `tbd_allowed` · `proposed`.
   */
  required_at: Record<string, string>
}

export interface FormationConcept {
  code: string
  note: string
  fields: Record<string, string>
  must_link: string[]
  conflict_on: string[]
  identity: { key: string[]; semantic: string; threshold: number }
  /** Поля, которые ставит система в свой момент: к правке не предлагаются. */
  system_fields: string[]
  /** Поля, которые ставит человек на своей сцене. */
  human_fields: string[]
  /** Пусто — у понятия своего вида нет (допущение ложится на факт). */
  kind?: FormationKind
}

export interface FormationOntology {
  version: string
  concepts: FormationConcept[]
}

/** Четыре вопроса сверки — больше служба задавать не вправе. */
export type ReconcileQuestion = 'duplicate' | 'contradiction' | 'connection' | 'gap'

/** Вердикт кандидата — та же четвёрка групп, что и у дифа синтеза. */
export type ReconcileVerdict = SynthesisVerdict

/** Что человек может сделать с находкой. Одно действие на карточку. */
export type ReconcileAction =
  | 'accept_new'
  | 'merge_into'
  | 'refine'
  | 'generalize'
  | 'link_basis'
  | 'mark_contested'
  | 'fix_input'
  | 'dismiss'

/** Отличие словами: находку без него сервер отбрасывает как брак. */
export interface FieldDifference {
  /** Как соотносятся значения словами: совпало · расходится · не сравнимо. */
  comparison: string
  field: string
  /** Значение кандидата — его собственными словами. */
  mine: string
  /** Значение принятого — его собственными словами. */
  theirs: string
  reason: string
}

/** Находка сверки: что нашли, чем сравнивали и что предлагается сделать. */
export interface ReconcileFinding {
  question: ReconcileQuestion
  question_word: string
  verdict: ReconcileVerdict
  target: string | null
  /** Чем нашли, словами: «по ключу» (без токенов) либо «по смыслу». */
  match: string
  confidence: number
  /** Пока не закрыто — сущности не будет. */
  blocking: boolean
  /** Имя незакрытой обязательной связи («owns→stakeholder»). */
  missing: string | null
  compared_fields: string[]
  basis: string[]
  /** Предложения, а не план: выбирает человек. */
  offers: ReconcileAction[]
  difference?: FieldDifference
}

/** Кандидат после сверки: его факт, его находки и то, что мешает принять. */
export interface ReconcileItem {
  local_id: string
  concept: string
  /** Кандидат-факт: ручной ввод — источник, равный документу по механике. */
  candidate_fact: string
  rank: Authority
  source: FactSourceView
  verdict: ReconcileVerdict
  verdict_word: string
  /** Действие, уже применённое человеком; пусто — решение не принято. */
  decided: ReconcileAction | null
  note: string
  blocking: string[]
  findings: ReconcileFinding[]
}

/** Запуск сверки. Живёт видом `synthesis_run`: механизм один на руку и синтез. */
export interface ReconcileRun {
  run: string
  status: string
  slice_fingerprint: string
  ontology_version: string
  /** Был ли живой вызов службы: по нему мера сверяется с журналом ИИ. */
  ai_called: boolean
  open: boolean
  note: string
  items: ReconcileItem[]
}

/** Кандидат на сверку: понятие онтологии плюс то, что внесли. */
export interface ReconcileCandidate {
  /** Местный номер строки ввода («c1») — им находка вернётся в ту же строку. */
  local_id: string
  concept: string
  payload: Record<string, unknown>
  origin?: 'manual' | 'synthesis'
}

/** Решение по находке — единственный путь изменения модели. */
export interface ReconcileDecision {
  local_id: string
  /** Номер находки в карточке кандидата: решение относится к находке. */
  finding: number
  action: ReconcileAction
  target?: string
  /** Почему так решили — без причины сервер решение не ставит. */
  reason: string
  author: string
}

/** Что изменилось в модели после решения человека. */
export interface ReconcileApplied {
  created: string[]
  updated: string[]
  links: string[]
  facts: string[]
  note: string
  /** Доля знаний в процентах — считает сервер. */
  coverage: number
}

export type ResearchStatus = 'formulated' | 'launched' | 'received' | 'parsed'

/** Что принято из результата по пяти классам — считает сервер. */
export interface ResearchAccepted {
  stakeholders: number
  programs: number
  norms: number
  applications: number
  analogs: number
}

/**
 * Место входа исследования. Ровно одно из двух: сцена либо точка — обе
 * названные или ни одной сервер отбивает словами, и выбирать за него нечего.
 */
export interface ResearchPlace {
  scene?: string
  gate?: string
}

/** Задача исследования полноты: вопросы, промпт, результат, цикл. */
export interface ResearchTask {
  id: string
  /** Место словами: «сцена 3» · «точка MCR». */
  place: string
  trigger: ResearchPlace
  questions: string[]
  slice_fingerprint: string
  prompt_version: string
  iteration: number
  status: ResearchStatus
  /** Материал результата; ранг doubtful до подтверждения источников человеком. */
  result_material: string
  note: string
  accepted: ResearchAccepted
  accepted_total: number
  /** Классы, по которым не принято ничего, — словами; ими идёт следующий цикл. */
  open: string[]
}

export type VerificationIssue = 'no_basis' | 'number_vs_fact' | 'contradiction' | 'stale'

/** Находка верификации: место в документе, род расхождения и объяснение. */
export interface VerificationItem {
  /** Номер находки в отчёте — им она переносится в замечание обзора. */
  n: number
  /** Адрес места (`mid`), а не документ вообще. */
  element: string
  issue: VerificationIssue
  issue_word: string
  /** Словами, с ОБОИМИ значениями и их рангами. */
  detail: string
  /** Предложение, а не действие: кнопки «исправить» у находки нет. */
  proposal: string
}

/** Отчёт верификации: снимок расхождений документа с полем на момент `at`. */
export interface VerificationReport {
  code: string
  document: string
  baseline: string
  baseline_name: string
  at: string
  status: 'open' | 'closed'
  open: boolean
  /** Сводка словами: «проверять нечего» либо счёт находок по родам. */
  summary: string
  total: number
  by_issue: Partial<Record<VerificationIssue, number>>
  items: VerificationItem[]
}

/** Тело материала при загрузке: текст, ссылка либо файл — и ранг доверия. */
export interface MaterialBody {
  name?: string
  /** Режим разбора (mission_memo · tor · datasheet …), не доверие. */
  kind?: string
  text?: string
  url?: string
  filename?: string
  file_base64?: string
  supersedes?: string | null
  author?: string
  /**
   * Ранг доверия источника — его называет человек при загрузке. Пусто:
   * на проекте поля знаний v2 ядро отвечает отказом «ранг доверия материала
   * обязателен», на проекте прохода выводит ранг по прежнему типу входного.
   */
  rank?: Authority
  /**
   * Роль документа (истина схем, `material.role`): ею решается, ЧТО из него
   * может образоваться. Цели рождает только устав; издатель норматива
   * стороной не бывает. Пусто — документ читается как обстановка.
   */
  role?: DocumentRole
}

/** Роли документа — перечень истины схем `material.role`. */
export type DocumentRole = 'charter' | 'tor' | 'regulatory' | 'context' | 'supplier' | 'heritage'

/** Роли словами — ими подписан выбор на форме загрузки. */
export const РОЛИ_ДОКУМЕНТА: { code: DocumentRole; word: string; hint: string }[] = [
  { code: 'charter', word: 'устав', hint: 'записка миссии: единственный источник целей, сервисов и горизонтов' },
  { code: 'tor', word: 'требования', hint: 'ТЗ заказчика: требования, ограничения, стороны и их нужды; целей проекта не порождает' },
  { code: 'regulatory', word: 'норматив', hint: 'акт: нормы, ограничения, сроки; издатель стороной не становится' },
  { code: 'context', word: 'обстановка', hint: 'исследование, аналитика: стороны-кандидаты, чужие цели, применимость' },
  { code: 'supplier', word: 'поставщик', hint: 'даташит, КП: параметры, решения, стоимости, риски' },
  { code: 'heritage', word: 'наследие', hint: 'уроки, типовые риски, параметры, обоснования' },
]

/** Тело ручного факта: кандидат-факт эксперта — учётка · роль · дата. */
export interface FactBody {
  subject?: string
  predicate?: string
  value?: string
  unit?: string | null
  kind?: string
  topic?: string | null
  material?: string | null
  author?: string
  mark?: SourceMark
  /** Роль автора в проекте: у руки эксперта якоря нет, есть роль. */
  role?: string
  /** Умолчание ставит приём знаний (`expert`), а не экран. */
  rank?: Authority
  /** Ворота поля знаний v2: ввод идёт через сверку — «SR-7#c1». */
  reconcile?: string
  /** Решение сверки, с которым ввод сохраняется. */
  decision?: string
}

export const api = {
  /** Документы проекта с полнотой к ступени. */
  documents: (project: string) =>
    вызов<{ items: DocView[] }>(`/documents?project=${encodeURIComponent(project)}`),

  document: (project: string, code: string, gate?: string) =>
    вызов<DocView>(`/documents/${code}?project=${encodeURIComponent(project)}` +
      (gate ? `&gate=${encodeURIComponent(gate)}` : '')),

  ensureDocument: (project: string, template: string, author: string) =>
    вызов<DocView>(`/documents?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ template, author }) }),

  addStatement: (project: string, code: string, тело: Record<string, unknown>) =>
    вызов<DocSection>(`/documents/${code}/statement?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /** Линии базирования документа: чем он уходил на точки. */
  docBaselines: (project: string, code: string) =>
    вызов<{ items: DocBaseline[] }>(
      `/documents/${code}/baselines?project=${encodeURIComponent(project)}`),

  /**
   * Базировать документ: снимок состояния под именем точки. Ворота KDP-A
   * держатся этим («документ не базирован: нет ни одной линии»), а кнопки
   * не было вовсе — маршрут стоял с шипа C, звать его было нечем
   * (владелец, 21.09).
   */
  baselineDocument: (project: string, code: string, тело: Record<string, unknown>) =>
    вызов<DocBaseline>(`/documents/${code}/baseline?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /**
   * «Написать связно»: раздел прозой живой модели. Маршрут стоит с шипа C,
   * вызова в клиенте не было — владелец 22.09: «кнопки написать связно тоже
   * нет». Отклонённый текст приходит кодом 422 вместе с причинами: показать
   * его человеку нужно, принять — нельзя.
   */
  writeSection: async (project: string, code: string, section: string, author: string) => {
    const о = await fetch(
      `/api/v2/documents/${code}/write?project=${encodeURIComponent(project)}`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ section, author }),
      },
    )
    const тело = await о.json().catch(() => ({}))
    if (о.status === 201 || о.status === 422) return тело as RenderedSection
    throw new ServerRefusal(тело?.error ?? `HTTP ${о.status}`, о.status)
  },

  /**
   * «Написать связно» фоновым заданием (шип 4 §4): ответ сразу — задание со
   * статусом; ответ из журнала приходит готовым. Опрос — documentJob.
   */
  writeSectionJob: (project: string, code: string, section: string, author: string) =>
    вызов<DocumentJob>(`/documents/${code}/write?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ section, author, background: true }) }),

  documentJob: (project: string, code: string, job: string) =>
    вызов<DocumentJob>(`/documents/${code}/jobs/${encodeURIComponent(job)}?project=${encodeURIComponent(project)}`),

  /**
   * Рецензия патчами: правка изложения человека поверх текста модели. Число
   * без опоры в правке — отказ кодом 422 с причинами, как у модели.
   */
  reviewSection: async (project: string, code: string, section: string, text: string, author: string) => {
    const о = await fetch(
      `/api/v2/documents/${code}/review?project=${encodeURIComponent(project)}`,
      { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ section, text, author }) },
    )
    const тело = await о.json().catch(() => ({}))
    if (о.status === 201 || о.status === 422) return тело as RenderedSection
    throw new ServerRefusal(тело?.error ?? `HTTP ${о.status}`, о.status)
  },

  /** «Принять как есть»: рендеринг принят рецензентом — раздел либо документ целиком. */
  acceptRendering: (project: string, code: string, author: string, section?: string) =>
    вызов<{ items: RenderedSection[] }>(`/documents/${code}/renderings/accept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author, section }) }),

  /** Печать фоновым заданием: Typst, если он есть; файл забирается printUrl с job. */
  printJob: (project: string, code: string, engine: 'auto' | 'typst' | 'pdfbox' = 'auto') =>
    вызов<DocumentJob>(`/documents/${code}/print/jobs?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ engine }) }),

  /** Принятые связные тексты разделов: что уже написано моделью. */
  renderings: (project: string, code: string) =>
    вызов<{ items: RenderedSection[] }>(
      `/documents/${code}/renderings?project=${encodeURIComponent(project)}`),

  docHints: (project: string, scene: string) =>
    вызов<{ items: DocHint[] }>(
      `/documents/hints?project=${encodeURIComponent(project)}&scene=${encodeURIComponent(scene)}`),

  /** Внешняя модель (ADR-048, шип G): только чтение. */
  externalModel: (project: string) =>
    вызов<ExternalModelView>(`/external-model?project=${encodeURIComponent(project)}`),

  /**
   * Роли в проекте: логин → роль. Экран точки называет, КТО решает, а не
   * показывает кнопку, отвечающую отказом (шип 1, п. 1.1). Пути /api/auth/*
   * — вне /api/v2, поэтому fetch напрямую; проекта без назначений — пусто.
   */
  projectRoles: async (project: string): Promise<Record<string, string>> => {
    const r = await fetch(`/api/auth/roles/${encodeURIComponent(project)}`)
    if (!r.ok) return {}
    const тело = await r.json().catch(() => ({}))
    return (тело && typeof тело === 'object' && !('error' in тело)) ? (тело as Record<string, string>) : {}
  },

  /** Роль проекта учётке (паспорт, сцена A1): сервер пускает только руководителя проекта. */
  setProjectRole: async (project: string, login: string, role: string) => {
    const r = await fetch('/api/auth/roles', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ project, login, role }),
    })
    if (!r.ok) throw new Error((await r.json().catch(() => ({})))?.error ?? `HTTP ${r.status}`)
  },

  /** ADR-066: владелец системы выступает от имени роли; пусто — своя. */
  actAs: async (role: string | null) => {
    const r = await fetch('/api/auth/act-as', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ role: role ?? '' }) })
    if (!r.ok) throw new Error((await r.json().catch(() => ({})))?.error ?? `HTTP ${r.status}`)
    return r.json() as Promise<{ acting_role: string | null; author: string }>
  },
  /** Вход через Telegram (ADR-065): пути /api/auth/* — вне /api/v2, поэтому fetch напрямую. */
  authStart: async () => {
    const r = await fetch('/api/auth/start', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' })
    if (!r.ok) throw new Error((await r.json().catch(() => ({})))?.error ?? `HTTP ${r.status}`)
    return r.json() as Promise<{ token: string; deep_link: string }>
  },
  authStatus: async (token: string) => {
    const r = await fetch(`/api/auth/status?token=${encodeURIComponent(token)}`)
    if (!r.ok) throw new Error((await r.json().catch(() => ({})))?.error ?? `HTTP ${r.status}`)
    return r.json() as Promise<{ status: string; login?: string; display_name?: string }>
  },

  /** Печать — файлом с сервера: ссылка, а не сборка PDF в браузере; `job` — готовое фоновое задание. */
  printUrl: (project: string, code: string, опции?: { engine?: string; job?: string }) =>
    `/api/v2/documents/${code}/print?project=${encodeURIComponent(project)}`
      + (опции?.engine ? `&engine=${encodeURIComponent(опции.engine)}` : '')
      + (опции?.job ? `&job=${encodeURIComponent(опции.job)}` : ''),

  /** Обмен (шип F): .sdoc и ReqIF собирает служба StrictDoc, знания и пакет точки — сервер. */
  sdocUrl: (project: string, grammar = false) =>
    `/api/v2/export/sdoc?project=${encodeURIComponent(project)}${grammar ? '&grammar=1' : ''}`,
  reqifUrl: (project: string) => `/api/v2/export/sdoc/reqif?project=${encodeURIComponent(project)}`,
  knowledgeZipUrl: (project: string) => `/api/v2/export/knowledge.zip?project=${encodeURIComponent(project)}`,

  /** Выгрузка картины (шип 4 §5): пять блоков с отпечатком среза — архивом. */
  pictureZipUrl: (project: string, task: string) =>
    `/api/v2/export/picture.zip?project=${encodeURIComponent(project)}&task=${encodeURIComponent(task)}`,
  pictureTasks: () => вызов<{ items: PictureTask[] }>('/export/picture/tasks'),
  verifyPicture: (project: string, task: string, fingerprint: string) =>
    вызов<{ ok: boolean; current: string; said: string; warning: string | null }>(
      `/export/picture/verify?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ task, fingerprint }) }),
  pointPackageUrl: (project: string, key: string) =>
    `/api/v2/points/${encodeURIComponent(key)}/package.zip?project=${encodeURIComponent(project)}`,
  knowledgeExport: (project: string) =>
    вызов<{ fingerprint: string; parts: { key: string; file: string; title: string; size_kb: number }[] }>(
      `/export/knowledge?project=${encodeURIComponent(project)}`),

  /** Темы поля знаний: предмет фактов до разрешения в сущность. */
  topics: (project: string) =>
    вызов<{ items: { id: string; label: string; scene: string | null; facts: number; resolved_to?: string | null }[] }>(
      `/topics?project=${encodeURIComponent(project)}`),

  disposeFact: (project: string, fact: string, disposition: string, reason: string, author: string,
    assumption?: { owner: string; confirm_by: string; validation: string; impact_if_wrong: string }) =>
    вызов<FactRow>(`/facts/${fact}/disposition?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ disposition, reason, author, assumption }) }),

  /** Тема разрешается в сущность проекта: к точке принятые факты обязаны найти адрес. */
  resolveTopic: (project: string, topic: string, entity: string, author: string) =>
    вызов<{ id: string; label: string; resolved_to: string | null; facts: number }>(
      `/topics/${encodeURIComponent(topic)}/resolve?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ entity, author }) }),

  materials: (project: string) =>
    вызов<{ items: MaterialRow[] }>(`/materials?project=${encodeURIComponent(project)}`),

  /** Предложения сцены: она начинается не с пустой формы. */
  suggestions: (project: string, scene: string) =>
    вызов<SceneSuggestions>(
      `/knowledge/suggestions?project=${encodeURIComponent(project)}&scene=${encodeURIComponent(scene)}`),

  /**
   * Принять выбранные действия плана. `notes` — то, что ворота приёма НЕ
   * пропустили, поимённо: без них экран промолчал бы о несозданном.
   */
  acceptPlan: (project: string, task: string, chosen: number[], author: string) =>
    вызов<{ created: number; codes: string[]; notes: string[]; coverage: number }>(
      `/intake/${task}/accept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ chosen, author }) }),

  knowledgeCoverage: (project: string) =>
    вызов<{ total: number; from_facts: number; from_manual_facts: number; manual: number; share_percent: number }>(
      `/knowledge/coverage?project=${encodeURIComponent(project)}`),

  /** Полка v2 одного вида: записи с документом (экран «Библиотека»). */
  shelves: (kind: string) =>
    вызов<{ items: { code: string; kind: string; doc: Record<string, unknown> }[] }>(`/shelves?kind=${encodeURIComponent(kind)}`),

  /** Живой разбор материала: факты, темы и задание с планом одним ответом. */
  atomize: (project: string, material: string, intent: string, author: string) =>
    вызов<{ task: string; note: string; accepted: number; refused: number; refusals: string[] }>(
      `/intake/atomize?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ material, intent, author }) }),

  /** Разбор фоновой задачей (ADR-069): ответ сразу — задание со статусом; готовое из журнала — сразу done. */
  atomizeJob: (project: string, material: string, intent: string, author: string) =>
    вызов<AtomizeJob>(
      `/intake/atomize?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ material, intent, author, background: true }) }),

  /** Опрос фонового разбора: готовый ответ применяется при этом обращении. */
  atomizeJobStatus: (project: string, job: string) =>
    вызов<AtomizeJob>(`/intake/jobs/${encodeURIComponent(job)}?project=${encodeURIComponent(project)}`),

  /** План задания — предпросмотр до нажатия: действия, ранг материала и судьба пакетного приёма. */
  taskPlan: (project: string, task: string) =>
    вызов<TaskPlan>(`/intake/${encodeURIComponent(task)}?project=${encodeURIComponent(project)}`),

  addTopic: (project: string, label: string, author: string) =>
    вызов<{ id: string; label: string; facts: number }>(`/topics?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ label, author }) }),

  /**
   * Факт руками — кандидат-факт ЭКСПЕРТА: источник у него не документ, а
   * человек (учётка · роль · дата). На проекте поля знаний v2 ввод идёт через
   * сверку: без `reconcile` сервер отвечает 409 «ввод не сверен» и называет
   * адрес сверки.
   */
  addFact: (project: string, тело: FactBody) =>
    вызов<FactRow>(`/facts?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  phase: (project: string) => вызов<Phase>(`/phase?project=${encodeURIComponent(project)}`),

  projects: () => вызов<{ items: ProjectRow[] }>('/projects'),
  passport: (project: string) => вызов<Passport>(`/passport?project=${encodeURIComponent(project)}`),
  /** Правка паспорта на месте: поля и/или даты точек; ответ несёт новую версию. */
  patchPassport: (
    project: string,
    тело: { fields?: Record<string, string>; gate_dates?: { gate: string; date: string }[]; author: string; reason?: string },
  ) =>
    вызов<{ code: string; version: number; changed: number; gate_dates_changed: number }>(
      `/passport?project=${encodeURIComponent(project)}`,
      { method: 'PATCH', body: JSON.stringify(тело) },
    ),

  plan: (project: string) =>
    вызов<{ planned: boolean; note?: string; gate_dates?: { gate: string; date: string }[]; scene_windows?: { scene: string; start: string; end: string; responsible?: string }[] }>(
      `/plan?project=${encodeURIComponent(project)}`),

  /** Окна сцен по умолчанию (карта фазы): считает сервер из шаблона и дат точек — план не утверждён. */
  planDefaults: (project: string) =>
    вызов<{ phase: string; start: string; note: string; gate_dates: { gate: string; date: string }[]; scene_windows: { scene: string; start: string; end: string }[] }>(
      `/plan/defaults?project=${encodeURIComponent(project)}`),

  setPlan: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string; version: number }>(`/plan?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /** Словарь (шип 4 §2): библиотека класса миссии и дельта проекта; кандидаты из документов. */
  glossary: (project: string, q = '', cls = '', status = '') =>
    вызов<{ items: GlossaryTerm[]; classes: Record<string, string>; candidates: number; note: string }>(
      `/glossary?project=${encodeURIComponent(project)}${q ? `&q=${encodeURIComponent(q)}` : ''}`
      + `${cls ? `&class=${encodeURIComponent(cls)}` : ''}${status ? `&status=${encodeURIComponent(status)}` : ''}`),
  glossaryAdd: (project: string, тело: Partial<GlossaryTerm> & { term_ru: string; author: string }) =>
    вызов<GlossaryTerm>(`/glossary?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),
  /** База знаний (шип 4 §2): гибридный поиск с фильтрами и перестроение индекса проекта. */
  search: (project: string, q: string, фильтры: Record<string, string> = {}, kinds: string[] = []) =>
    вызов<{ items: SearchHit[]; vector: boolean; note: string }>(
      `/search?project=${encodeURIComponent(project)}&q=${encodeURIComponent(q)}`
      + Object.entries(фильтры).filter(([, з]) => з).map(([к, з]) => `&${к}=${encodeURIComponent(з)}`).join('')
      + (kinds.length ? `&kind=${encodeURIComponent(kinds.join(','))}` : '')),
  indexRebuild: (project: string) =>
    вызов<{ blocks: number; written: number; removed: number; embedded: number; vector: boolean; note: string }>(
      `/index/rebuild?project=${encodeURIComponent(project)}`, { method: 'POST' }),
  /** Привязать стороны и узлы проекта к словарю: термин по имени/коду либо кандидат. */
  glossaryLink: (project: string) =>
    вызов<{ linked: number; candidates: number; notes: string[]; note: string }>(
      `/glossary/link?project=${encodeURIComponent(project)}`, { method: 'POST', body: JSON.stringify({ author: 'инженер' }) }),
  /** Решение по кандидату — принять · отклонить (с причиной) · слить синонимом в принятый (into). */
  glossaryDecide: (project: string, code: string, действие: 'accept' | 'reject' | 'merge',
    тело: { author: string; reason?: string; into?: string; definition?: string }) =>
    вызов<GlossaryTerm>(`/glossary/${encodeURIComponent(code)}/${действие}?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  openProject: (тело: Record<string, unknown>) =>
    вызов<Phase>('/projects', { method: 'POST', body: JSON.stringify(тело) }),

  intent: (project: string, тело: Record<string, unknown>) =>
    вызов<{ id: string; status: string; phase: Phase }>(
      `/intent?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) },
    ),

  /** З-03: правка принятой сущности на месте — новая версия, провенанс «правка инженера»; пустое значение снимает поле. */
  patchEntity: (project: string, code: string, fields: Record<string, unknown>, author = 'инженер', reason?: string) =>
    вызов<{ id: string; code: string; version: number; changed: number; note?: string }>(
      `/entities/${encodeURIComponent(code)}?project=${encodeURIComponent(project)}`,
      { method: 'PATCH', body: JSON.stringify({ fields, author, reason }) }),

  /**
   * Общее заведение записи по истине (27.09): «+ завести» карточки объекта —
   * функция, обмен, элемент обмена, КЕ, логический компонент. Ссылки — кодами.
   */
  /** Н3: принять типовые ограничения класса — запись остаётся типовой, статус «принято». */
  acceptConstraints: (project: string, codes: string[], author: string) =>
    вызов<{ accepted: number; already: number }>(
      `/constraints/accept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ codes, author }) }),

  createEntity: (project: string, kind: string, fields: Record<string, unknown>, author = 'инженер') =>
    вызов<{ code: string; id: string; kind: string; version: number }>(
      `/entities?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ kind, fields, author }) }),

  /** Связи записи: от неё и к ней, с обоснованием (общий маршрут связей). */
  links: (project: string, code: string, type?: string) =>
    вызов<{ items: LinkRow[] }>(
      `/links?project=${encodeURIComponent(project)}&code=${encodeURIComponent(code)}` + (type ? `&type=${encodeURIComponent(type)}` : '')),

  /** Связь по истине: вид из перечня, обоснование — где истина его требует. */
  addLink: (project: string, тело: { type: string; from: string; to: string; rationale?: string; subtype?: string }, author = 'инженер') =>
    вызов<{ id: string; type: string; exists?: boolean }>(
      `/links?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ ...тело, author }) }),

  removeLink: (project: string, id: string, author = 'инженер') =>
    вызов<{ id: string; removed: boolean }>(
      `/links/remove?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ id, author }) }),

  /** Вердикты по позициям экспертизы точки (A12): пустой вердикт снимает запись. */
  positions: (project: string, gate: string, positions: { artifact: string; verdict: string; note?: string }[], author = 'инженер') =>
    вызов<{ gate: string; reviewed: number }>(
      `/points/${encodeURIComponent(gate)}/positions?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ positions, author }) }),

  /** Вид для экрана: поля, русские имена, стадии, перечни со значениями. */
  kind: (code: string) => вызов<KindSpec>(`/kinds/${encodeURIComponent(code)}`),

  /** История записи для карточки объекта: версии, кто, когда, что изменилось. */
  entityHistory: (project: string, code: string) =>
    вызов<{ code: string; kind: string; items: EntityVersion[] }>(
      `/entities/${encodeURIComponent(code)}/history?project=${encodeURIComponent(project)}`),

  /**
   * Носитель заведённой нужде (связь owns): сторона добавляется к носителям;
   * `remove` снимает её (последнего носителя сервер не снимет), `replace` —
   * делает единственной.
   */
  needOwner: (project: string, need: string, owner: string, опции: { remove?: boolean; replace?: boolean; author?: string; rationale?: string } = {}) =>
    вызов<{ need: string; owner: string; owners: string[] }>(`/needs/${encodeURIComponent(need)}/owner?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ owner, ...опции }) }),

  /** Единицы справочника для выбора: величины без единицы не бывает. */
  units: () => вызов<{ items: UnitRow[]; count: number; why?: string }>('/units'),

  entities: (project: string, kind: string) =>
    вызов<{ items: EntityRow[] }>(
      `/entities?project=${encodeURIComponent(project)}&kind=${encodeURIComponent(kind)}`,
    ),

  addStakeholder: (project: string, тело: Record<string, unknown>) =>
    вызов<{ id: string; code: string }>(
      `/stakeholders?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) },
    ),

  addNeed: (project: string, тело: Record<string, unknown>) =>
    вызов<{ id: string; code: string }>(
      `/needs?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) },
    ),

  addConstraint: (project: string, тело: Record<string, unknown>) =>
    вызов<{ id: string; code: string }>(
      `/constraints?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) },
    ),

  addService: (project: string, тело: Record<string, unknown>) =>
    вызов<{ id: string; code: string }>(
      `/services?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) },
    ),

  addGoal: (project: string, тело: Record<string, unknown>) =>
    вызов<{ id: string; code: string }>(
      `/goals?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) },
    ),

  /**
   * Положить материал. Ранг доверия идёт с формы полем `rank`; в ответе
   * тот ранг, который ПОСТАВИЛО ядро, — форма показывает не то, что отправила,
   * а то, с чем материал теперь живёт.
   */
  putMaterial: (project: string, тело: MaterialBody) =>
    вызов<{
      code: string; chars: number; from_url: boolean
      rank?: Authority; rank_note?: string
      extracted_from?: string; snapshot_renderer?: string; snapshot_date?: string
      supersedes?: string
      /** Карта пробелов устава — приходит только при роли «устав». */
      gaps?: GapBrief
    }>(`/materials?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  intake: (project: string, material: string, intent: string) =>
    вызов<IntakeResult>(`/intake?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ material, intent }) }),

  facts: (project: string) => вызов<{ items: FactRow[] }>(`/facts?project=${encodeURIComponent(project)}`),

  coverage: (project: string) => вызов<CoverageMatrix>(`/coverage?project=${encodeURIComponent(project)}`),

  /** Матрица применимости (шип 4 §5): считается сервером по возможностям и границам устава. */
  opportunities: (project: string) => вызов<ApplicabilityMatrix>(`/opportunities?project=${encodeURIComponent(project)}`),

  /** Решение по применимости — человеком: принять · отклонить с причиной. */
  decideOpportunity: (project: string, code: string, status: 'accepted' | 'rejected' | 'proposed', reason = '', author = 'инженер') =>
    вызов<OpportunityRow>(`/opportunities/${encodeURIComponent(code)}/decide?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ status, reason, author }) }),

  myTasks: (project: string, role?: string) =>
    вызов<{ project: string; items: TaskRow[]; note: string }>(
      `/my-tasks?project=${encodeURIComponent(project)}${role ? `&role=${encodeURIComponent(role)}` : ''}`,
    ),

  // --- волна 3: требования, базирование, архитектура ---

  requirements: (project: string) =>
    вызов<{ items: RequirementRow[] }>(`/requirements?project=${encodeURIComponent(project)}`),

  addRequirement: (project: string, тело: Record<string, unknown>) =>
    вызов<RequirementRow>(`/requirements?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  lint: (statement: string, ears: string) =>
    вызов<{ notes: LintNote[]; clean: boolean }>('/requirements/lint',
      { method: 'POST', body: JSON.stringify({ statement, ears }) }),

  baselines: (project: string) =>
    вызов<{ items: BaselineRow[] }>(`/baselines?project=${encodeURIComponent(project)}`),

  baselineBlockers: (project: string, kind: string, gate: string) =>
    вызов<{ items: Blocker[]; note: string }>(
      `/baselines/blockers?project=${encodeURIComponent(project)}&kind=${kind}&gate=${encodeURIComponent(gate)}`,
    ),

  baseline: (project: string, тело: Record<string, unknown>) =>
    вызов<BaselineRow>(`/baselines?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  suspects: (project: string) =>
    вызов<{ items: SuspectRow[] }>(`/suspects?project=${encodeURIComponent(project)}`),

  confirmSuspect: (project: string, link: string, author: string) =>
    вызов<{ confirmed: string }>(
      `/suspects/${encodeURIComponent(link)}/confirm?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) },
    ),

  /** Что даст взятие каркаса: полка, правило и сколько узлов придёт. */
  frame: (project: string) =>
    вызов<{ shelf: string; rule?: string; levels?: number; nodes?: number; already?: number; note: string }>(
      `/components/frame?project=${encodeURIComponent(project)}`),

  /** Взять каркас состава с полки класса миссии (сцена 7). */
  takeFrame: (project: string, author = 'инженер') =>
    вызов<{ shelf: string; created: number; already: number; levels: number; note: string }>(
      `/components/frame?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  /**
   * Режимы аппарата (сцена 9, ConOps §4): машина состояний узла.
   *
   * Поля — истина схем `state_machine`: состояния `{code, name, kind}`,
   * начальное состояние и переходы `{from, to, trigger}`.
   */
  modes: (project: string) =>
    вызов<{ items: ModeMachineRow[] }>(`/modes?project=${encodeURIComponent(project)}`),

  saveModes: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string }>(`/modes?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /** Операционные сценарии (сцена 9, ConOps §5): цепочка шагов с участниками. */
  scenarios: (project: string) =>
    вызов<{ items: ScenarioRow[] }>(`/scenarios?project=${encodeURIComponent(project)}`),

  addScenario: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string }>(`/scenarios?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /** Сценарии предложением из сервисов проекта и цепочек Arcadia — один вызов. */
  proposeScenarios: (project: string, author: string) =>
    вызов<ScenarioProposal>(`/scenarios/propose?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),
  scenarioProposal: (project: string) =>
    вызов<ScenarioProposal | { run: ''; note: string }>(`/scenarios/propose?project=${encodeURIComponent(project)}`),
  acceptScenarioProposal: (project: string, run: string, chosen: string[], author: string) =>
    вызов<{ run: string; created: string[]; skipped: string[]; note: string }>(
      `/scenarios/propose/${encodeURIComponent(run)}/accept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ chosen, author }) },
    ),
  undoScenarioProposal: (project: string, run: string, author: string) =>
    вызов<{ run: string; cancelled: number; note: string }>(
      `/scenarios/propose/${encodeURIComponent(run)}/undo?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) },
    ),

  components: (project: string) =>
    вызов<{ items: ComponentRow[] }>(`/components?project=${encodeURIComponent(project)}`),

  addComponent: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string; id: string }>(`/components?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  componentCard: (project: string, code: string, gate: string) =>
    вызов<ComponentCard>(
      `/components/${encodeURIComponent(code)}?project=${encodeURIComponent(project)}&gate=${gate}`,
    ),

  deploy: (project: string, тело: Record<string, unknown>) =>
    вызов<{ behaviour: string; node: string }>(`/components/deploy?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  technologies: (project: string) =>
    вызов<{ items: TechnologyRow[] }>(`/technologies?project=${encodeURIComponent(project)}`),

  addTechnology: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string }>(`/technologies?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  maturation: (project: string) =>
    вызов<{ items: MaturationRow[] }>(`/maturation?project=${encodeURIComponent(project)}`),

  risks: (project: string) =>
    вызов<{ items: RiskRow[] }>(`/risks?project=${encodeURIComponent(project)}`),

  addRisk: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string }>(`/risks?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /** Закрытие риска решением словами: чем снят или почему принят; кем и когда пишет сервер. */
  closeRisk: (project: string, code: string, resolution: string, author: string) =>
    вызов<{ code: string; status: string; version: number }>(
      `/risks/${encodeURIComponent(code)}/close?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ resolution, author }) },
    ),

  /** Возврат в открытые — с причиной: почему решение о закрытии не держится. */
  reopenRisk: (project: string, code: string, reason: string, author: string) =>
    вызов<{ code: string; status: string; version: number }>(
      `/risks/${encodeURIComponent(code)}/reopen?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ reason, author }) },
    ),

  oda: (project: string) =>
    вызов<{ items: OdaRow[] }>(`/oda?project=${encodeURIComponent(project)}`),

  addOda: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string }>(`/oda?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  wbs: (project: string) =>
    вызов<{ items: WbsRow[] }>(`/wbs?project=${encodeURIComponent(project)}`),

  wbsOffer: (project: string) =>
    вызов<{ items: WbsOffer[]; total: number; recommended: number; taken: number }>(
      `/wbs/offer?project=${encodeURIComponent(project)}`),

  /** Пусто в codes — рекомендованный набор: пакеты с парой плюс сквозные. */
  takeWbs: (project: string, codes: string[] = []) =>
    вызов<{ taken: number; already: number; total: number }>(
      `/wbs/take?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ codes, author: 'стенд' }) }),

  estimate: (project: string, тело: Record<string, unknown>) =>
    вызов<{ min: number; max: number }>(`/wbs/estimate?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  concept: (project: string) =>
    вызов<{ items: ConceptRow[] }>(`/concept?project=${encodeURIComponent(project)}`),

  setConcept: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string }>(`/concept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  architecture: (project: string) =>
    вызов<{ layers: ArchLayer[] }>(`/architecture?project=${encodeURIComponent(project)}`),

  parameters: (project: string, component?: string) =>
    вызов<{ items: ParameterRow[] }>(
      `/parameters?project=${encodeURIComponent(project)}` +
      (component ? `&component=${encodeURIComponent(component)}` : ''),
    ),

  addParameter: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string; id: string }>(`/parameters?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  models: (project: string) =>
    вызов<{ items: ModelRow[] }>(`/models?project=${encodeURIComponent(project)}`),

  takeModels: (project: string, author: string) =>
    вызов<{ taken: number }>(`/models/take?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  runModel: (project: string, model: string, outputs: RunOutput[], author: string) =>
    вызов<{ code: string; at: string; proxy: boolean }>(
      `/models/${encodeURIComponent(model)}/run?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ outputs, author }) }),

  /** Верификация модели — решение с основанием: после прогона (условие A6). */
  verifyModel: (project: string, model: string, status: string, note: string, author: string) =>
    вызов<{ code: string; verification: string }>(
      `/models/${encodeURIComponent(model)}/verify?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ status, note, author }) }),

  budget: (project: string, kind: string, gate: string) =>
    вызов<Budget>(`/budget?project=${encodeURIComponent(project)}` +
      `&kind=${encodeURIComponent(kind)}&gate=${encodeURIComponent(gate)}`),

  variants: (project: string) =>
    вызов<{ note: string; items: VariantRow[] }>(`/variants?project=${encodeURIComponent(project)}`),

  /**
   * Завести вариант построения. Маршрут стоит с волны 4, а экран вариантов
   * только читал — §2 отчёта о концепции миссии наполниться не мог, и KDP-A
   * держалась этим (владелец, 21.09).
   */
  addVariant: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string }>(`/variants?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /** Порог показателя: чем вариант отсеивается. Ключ тот же, что у показателя. */
  /** Критерии оценки миссии (З-08): реестр проекта и базовый набор истины. */
  criteria: (project: string) =>
    вызов<{ items: { code: string; key: string; title: string; group: string; worse_if: string; threshold: number | null }[] }>(
      `/criteria?project=${encodeURIComponent(project)}`),
  criteriaBase: () =>
    вызов<{ items: { key: string; title: string; direction: string; group: string; worse_if: string }[] }>('/criteria/base'),

  setCriterion: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string }>(`/criteria?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  impact: (project: string, code: string, depth = 2) =>
    вызов<ImpactGraph>(`/impact?project=${encodeURIComponent(project)}` +
      `&code=${encodeURIComponent(code)}&depth=${depth}`),

  passGate: (project: string, gate: string, author: string) =>
    вызов<Phase>(`/gates/${encodeURIComponent(gate)}/pass?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  /** Точки фазы: критерии, экспертиза, замечания, решение, матрица. */
  points: (project: string) => вызов<PointsView>(`/points?project=${encodeURIComponent(project)}`),
  addFinding: (project: string, gate: string, тело: { text: string; returns_to_scene: string; question?: string; kind?: string }) =>
    вызов<Finding>(`/points/${encodeURIComponent(gate)}/findings?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),
  closeFinding: (project: string, code: string, note: string) =>
    вызов<Finding>(`/findings/${encodeURIComponent(code)}/close?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ note }) }),
  /** Решение по точке: approve · return · defer — роль и блокирующие проверяет сервер. */
  decide: (project: string, gate: string, outcome: string, note: string) =>
    вызов<Phase & { point: Gate }>(`/points/${encodeURIComponent(gate)}/decide?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ outcome, note }) }),

  // --- Знания v2: синтез · сверка · исследование · верификация -------------
  //
  // Все адреса под флагом проекта `knowledge_v2`: на проекте прохода ПМИ-5
  // сервер отвечает 409 и словами «что делать» — экран показывает их как есть
  // (текст отказа доезжает в ServerRefusal.body.what_to_do).

  /**
   * Сформировать постановку из поля. Сервер отвечает ЗАДАНИЕМ (202 queued |
   * running), экран опрашивает synthesisState — как atomizeJob (ADR-069).
   * Готовый ответ из журнала по тому же отпечатку среза приходит сразу
   * `done` с `cached: true`, и второго живого вызова не случается.
   */
  synthesize: (project: string, trigger = 'manual', author = 'инженер') =>
    вызов<SynthesisRun>(`/synthesis/runs?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ trigger, author }) }),

  /** Опрос запуска: готовый ответ службы применяется при этом обращении. */
  synthesisState: (project: string, run: string) =>
    вызов<SynthesisRun>(
      `/synthesis/runs/${encodeURIComponent(run)}?project=${encodeURIComponent(project)}`),

  /** Журнал запусков без предложений: диф раскрывается по одному запуску. */
  synthesisRuns: (project: string) =>
    вызов<{ items: SynthesisRun[] }>(`/synthesis/runs?project=${encodeURIComponent(project)}`),

  /** Диф последнего доведённого запуска — то, что показывает вкладка постановки. */
  synthesisDiff: (project: string) =>
    вызов<SynthesisDiffView>(`/synthesis/diff?project=${encodeURIComponent(project)}`),

  /** «Поле изменилось: N» — число считает сервер, экран его показывает. */
  synthesisPending: (project: string) =>
    вызов<FieldDrift>(`/synthesis/pending?project=${encodeURIComponent(project)}`),

  /**
   * Принять отмеченные предложения — через сверку, теми же четырьмя
   * вопросами, что и ручной ввод. Заводится только названное «новым»:
   * узнанное принятое остаётся в `pending` и решается человеком.
   * Незакрытая обязательная связь — 422 с именем связи в `body.missing`.
   */
  /** Решение по предложениям, кроме приёма: отклонить · отложить · вернуть в работу. */
  declineSynthesis: (
    project: string,
    run: string,
    chosen: string[],
    decision: 'rejected' | 'deferred' | 'pending',
    author = 'инженер',
    reason?: string,
  ) =>
    вызов<{ run: string; decision: string; touched: number; deferred: number; rejected: number; note: string }>(
      `/synthesis/runs/${encodeURIComponent(run)}/decline?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ chosen, decision, author, reason }) },
    ),

  acceptSynthesis: (
    project: string,
    run: string,
    chosen: string[],
    author: string,
    reason?: string,
    role?: string,
    /**
     * Правки полей предложений до приёма: {предложение: {поле: значение}}.
     * Проверяет их сервер истиной схем — поле вне вида и значение вне
     * перечня отбиваются словами.
     */
    edits?: Record<string, Record<string, string>>,
  ) =>
    вызов<SynthesisAccepted>(
      `/synthesis/runs/${encodeURIComponent(run)}/accept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ chosen, author, reason, role, edits }) }),

  /**
   * Прочитать документ в постановку ОДНИМ вызовом (РЕШЕНИЕ-ЧИТАТЬ-СМЫСЛ).
   * Возвращает код запуска: дальше экран показывает его диф тем же путём,
   * что и синтез из поля.
   */
  readDocument: (project: string, material: string, author: string) =>
    вызов<{ run: string; material: string; note: string; proposals: number }>(
      `/intake/read?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ material, author }) }),

  /**
   * Деривация требований узла вниз (§2.1 шипа 6): помощник кладёт предложения
   * ручным прогоном постановки. Возвращает код прогона — кнопка узла ведёт по
   * нему в «Предложения».
   */
  deriveRequirements: (project: string, node: string, author = 'инженер') =>
    вызов<{ run: string; node: string; note: string; proposals: number }>(
      `/requirements/derive-node?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ node, author }) }),

  /**
   * Вывести функции из шагов сценариев (§2.2 шипа 6): помощник кладёт
   * предложения ручным прогоном постановки. Проект целиком. Возвращает код
   * прогона — кнопка сцены 9 ведёт по нему в «Предложения».
   */
  deriveFunctions: (project: string, author = 'инженер') =>
    вызов<{ run: string; note: string; proposals: number }>(
      `/functions/derive?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  /**
   * Стыки из обменов узла (§2.3 шипа 6): помощник кладёт предложения ручным
   * прогоном постановки. Срез — узел: обмены через его границу и внешние
   * участники сценариев. Возвращает код прогона — кнопка A4/A5 карточки узла
   * ведёт по нему в «Предложения».
   */
  deriveInterfaces: (project: string, node: string, author = 'инженер') =>
    вызов<{ run: string; node: string; note: string; proposals: number }>(
      `/interfaces/derive-node?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ node, author }) }),

  /**
   * Анкета узла из паспорта изделия (§2.4 шипа 6): машина находит поставщика
   * узла и его документ роли supplier, модель выпишет величины анкеты с цитатами
   * и якорями. Возвращает код прогона — кнопка «параметры» строки долга узла
   * ведёт по нему в «Предложения».
   */
  deriveParameters: (project: string, node: string, author = 'инженер') =>
    вызов<{ run: string; node: string; note: string; proposals: number }>(
      `/parameters/derive-datasheet?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ node, author }) }),

  /**
   * Риски из разрывов фазы (§2.5 шипа 6): машина находит разрывы сама (TRL,
   * грани лестницы, запас бюджета, цели без требований), модель лишь пишет
   * формулировку; модели нет — шаблонные формулировки. Возвращает код прогона —
   * кнопка реестра рисков ведёт по нему в «Предложения».
   */
  deriveRisks: (project: string, author = 'инженер') =>
    вызов<{ run: string; note: string; proposals: number }>(
      `/risks/derive-gaps?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  // --- документ как источник — целиком (шип 4 §3) ---

  /** Канон материала: блоки с якорями — из них экран собирает разделы для приёма «по разделам». */
  intakeCanon: (project: string, material: string) =>
    вызов<{ blocks: { anchor: string; kind: string; text: string }[]; fingerprint: string }>(
      `/intake/canon?project=${encodeURIComponent(project)}&material=${encodeURIComponent(material)}`),

  /** Досье документа: резюме, прогоны, вклад, сущности со ссылками, полезность. */
  dossier: (project: string, code: string) =>
    вызов<Dossier>(`/materials/${encodeURIComponent(code)}/dossier?project=${encodeURIComponent(project)}`),

  /** Карта пробелов устава по двенадцати пунктам записки миссии. */
  charterGaps: (project: string, code: string) =>
    вызов<GapMap>(`/materials/${encodeURIComponent(code)}/gaps?project=${encodeURIComponent(project)}`),

  /** Откат вклада документа одним действием — с причиной. */
  rollbackMaterial: (project: string, code: string, reason: string, author = 'инженер') =>
    вызов<RollbackReport>(`/materials/${encodeURIComponent(code)}/rollback?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ reason, author }) }),

  /** Приём документа режимом: целиком · по разделам · выборочно · только в контекст · отклонить. */
  acceptMaterial: (project: string, code: string, тело: { mode: AcceptMode; sections?: string[]; chosen?: number[]; reason?: string; author?: string }) =>
    вызов<DocumentAcceptReport>(`/materials/${encodeURIComponent(code)}/accept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author: 'инженер', ...тело }) }),

  /** Оценка полезности документа человеком — одной строкой. */
  usefulnessNote: (project: string, code: string, note: string, author = 'инженер') =>
    вызов<Dossier>(`/materials/${encodeURIComponent(code)}/usefulness?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ note, author }) }),

  /** Второй взгляд: сущность → на чём стоит (основания с якорями и ролями документов). */
  basis: (project: string, code: string) =>
    вызов<BasisView>(`/entities/${encodeURIComponent(code)}/basis?project=${encodeURIComponent(project)}`),

  /** Библиотека проекта: взять разобранный документ из другого проекта — без вызова модели. */
  takeMaterial: (project: string, fromProject: string, material: string, author = 'инженер') =>
    вызов<TakeMaterialReport>(`/materials/take?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ from_project: fromProject, material, author }) }),

  /** Партия каталога: несколько документов сразу, разбор — очередью. */
  materialsBatch: (project: string, items: BatchItem[], author = 'инженер') =>
    вызов<BatchStarted>(`/materials/batch?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ items, author }) }),

  /** Сводка партии по кодам: документов · фактов · противоречий · дублей источников. */
  batchSummary: (project: string, codes: string[]) =>
    вызов<BatchSummary>(`/materials/batch?project=${encodeURIComponent(project)}&codes=${encodeURIComponent(codes.join(','))}`),

  /**
   * Назначить документу роль, не перезагружая его — тем же правилом, что при
   * загрузке: устав в проекте один; у устава ответ несёт карту пробелов.
   */
  setMaterialRole: (project: string, code: string, role: DocumentRole, author = 'инженер') =>
    вызов<{ code: string; role: DocumentRole; gaps?: GapMap }>(
      `/materials/${encodeURIComponent(code)}/role?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ role, author }) }),

  /**
   * Отменить принятый пакет целиком: заведённое снимается с учёта, факты
   * остаются. Приём обратим — иначе человек не решится нажать «принять всё».
   */
  /**
   * Отмена приёма. Без кодов — пакет целиком; с кодами — «снять принятие» для
   * выборки: остальное в пакете остаётся и по-прежнему отменяется разом.
   */
  undoSynthesis: (project: string, run: string, author: string, chosen?: string[]) =>
    вызов<{ run: string; undone: number; left_in_batch: number; cancelled: string[]; already_gone: string[]; note: string }>(
      `/synthesis/runs/${encodeURIComponent(run)}/undo?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(chosen && chosen.length > 0 ? { author, chosen } : { author }) }),

  /**
   * Раздача нужд по целям и сервисам одним вызовом (решение владельца 17.09):
   * полные перечни проекта → карта связей предложениями. Ничего не заводится
   * само — приём отдельным кликом, обратимый.
   */
  distributeNeeds: (project: string, author = 'инженер') =>
    вызов<DistributionRun>(`/intake/distribute?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  /** Последняя раздача проекта; без раздачи — объяснение словами (различать по `links`). */
  distribution: (project: string) =>
    вызов<DistributionRun | NoDistribution>(`/intake/distribute?project=${encodeURIComponent(project)}`),

  acceptDistribution: (project: string, run: string, chosen: string[], author = 'инженер', reason?: string) =>
    вызов<DistributionAccepted>(
      `/intake/distribute/${encodeURIComponent(run)}/accept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ chosen, author, reason }) }),

  undoDistribution: (project: string, run: string, author = 'инженер') =>
    вызов<{ run: string; unlinked: number; note: string }>(
      `/intake/distribute/${encodeURIComponent(run)}/undo?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  /**
   * Раздача ТРЕБОВАНИЙ по целям (20.09): карта «требование → цели» с причиной.
   *
   * Тот же порядок, что у раздачи нужд, и те же типы ответа: слева то, что
   * раздают (здесь — требование), справа цель. Записывается источник
   * требования — условие сцены 8 смотрит на него.
   */
  requirementCard: (project: string, code: string) =>
    вызов<RequirementCard>(`/requirements/${encodeURIComponent(code)}/card?project=${encodeURIComponent(project)}`),

  distributeGoals: (project: string, author = 'инженер') =>
    вызов<DistributionRun>(`/requirements/coverage?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  goalCoverage: (project: string) =>
    вызов<DistributionRun | NoDistribution>(`/requirements/coverage?project=${encodeURIComponent(project)}`),

  acceptGoalCoverage: (project: string, run: string, chosen: string[], author = 'инженер', reason?: string) =>
    вызов<DistributionAccepted>(
      `/requirements/coverage/${encodeURIComponent(run)}/accept?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ chosen, author, reason }) }),

  undoGoalCoverage: (project: string, run: string, author = 'инженер') =>
    вызов<{ run: string; unlinked: number; note: string }>(
      `/requirements/coverage/${encodeURIComponent(run)}/undo?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  /**
   * Одна раздача связей (шип 1): вид связи из реестра — параметром.
   * covers · derives_from · allocated_to; четвёртая — функции → узлы (сцена 7).
   */
  proposeLinks: (project: string, type: string, author = 'инженер') =>
    вызов<DistributionRun & { type: string }>(
      `/links/propose?project=${encodeURIComponent(project)}&type=${encodeURIComponent(type)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),
  linkProposal: (project: string, type: string) =>
    вызов<(DistributionRun | NoDistribution) & { type: string }>(
      `/links/propose?project=${encodeURIComponent(project)}&type=${encodeURIComponent(type)}`),
  acceptLinks: (project: string, type: string, run: string, chosen: string[], author = 'инженер', reason?: string) =>
    вызов<DistributionAccepted>(
      `/links/propose/${encodeURIComponent(run)}/accept?project=${encodeURIComponent(project)}&type=${encodeURIComponent(type)}`,
      { method: 'POST', body: JSON.stringify({ chosen, author, reason }) }),
  undoLinks: (project: string, type: string, run: string, author = 'инженер') =>
    вызов<{ run: string; unlinked: number; note: string }>(
      `/links/propose/${encodeURIComponent(run)}/undo?project=${encodeURIComponent(project)}&type=${encodeURIComponent(type)}`,
      { method: 'POST', body: JSON.stringify({ author }) }),

  /** Функции системы (SA/LA) с узлами, на которые они распределены, — кодами. */
  functions: (project: string) =>
    вызов<{ items: { code: string; id: string; name?: string; layer?: string; allocated_to?: string[] }[] }>(
      `/functions?project=${encodeURIComponent(project)}`),

  /** Стыки проекта: сцена A4 отбирает стыки своего узла, A5 читает все. */
  interfaces: (project: string) =>
    вызов<{ items: InterfaceRow[] }>(`/interfaces?project=${encodeURIComponent(project)}`),

  addInterface: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string; id: string }>(`/interfaces?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /** Бюджеты (масса · мощность · линия…): записи вида «бюджет» — корень свёртки и политика резервов. */
  budgets: (project: string) =>
    вызов<{ items: BudgetRow[] }>(`/budgets?project=${encodeURIComponent(project)}`),

  addBudget: (project: string, тело: Record<string, unknown>) =>
    вызов<{ code: string; id: string }>(`/budgets?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /** Истина онтологии наружу: по ней экран объясняет, откуда взялось понятие. */
  formationOntology: (project: string) =>
    вызов<FormationOntology>(`/ontology/formation?project=${encodeURIComponent(project)}`),

  /**
   * Сверить ввод. Модель НЕ меняется: заводятся только кандидаты-факты и
   * запись запуска. Батч идёт ОДНИМ запросом — десять строк ввода дают один
   * запуск и одну запись в журнале ИИ.
   *
   * @param semantic звать ли вторую ступень (смысл) там, где ключ не совпал
   */
  reconcile: (
    project: string,
    candidates: ReconcileCandidate[],
    author: string,
    role: string,
    semantic = false,
  ) =>
    вызов<ReconcileRun>(`/reconcile?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ candidates, author, role, semantic }) }),

  /** Решение человека по находке — единственный путь изменения модели. */
  reconcileApply: (project: string, run: string, решение: ReconcileDecision) =>
    вызов<ReconcileApplied>(
      `/reconcile/${encodeURIComponent(run)}/apply?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(решение) }),

  /** Запуски с нерешёнными кандидатами: что ждёт человека. */
  reconcileOpen: (project: string) =>
    вызов<{ items: ReconcileRun[]; count: number }>(
      `/reconcile?project=${encodeURIComponent(project)}&status=open`),

  /** Повторное чтение запуска: идемпотентно, живого вызова не делает. */
  reconcileRun: (project: string, run: string) =>
    вызов<ReconcileRun>(
      `/reconcile/${encodeURIComponent(run)}?project=${encodeURIComponent(project)}`),

  /** Задачи исследования полноты проекта. */
  research: (project: string) =>
    вызов<{ items: ResearchTask[] }>(`/research?project=${encodeURIComponent(project)}`),

  researchTask: (project: string, task: string) =>
    вызов<ResearchTask>(
      `/research/${encodeURIComponent(task)}?project=${encodeURIComponent(project)}`),

  /**
   * Сформулировать вопросы для места входа. Пустые `questions` — сервер
   * соберёт их по пяти классам из среза поля; снять и дописать может
   * человек, придумать шестой класс не может.
   */
  formulateResearch: (
    project: string,
    place: ResearchPlace,
    author: string,
    questions: string[] = [],
  ) =>
    вызов<ResearchTask>(`/research?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ ...place, author, questions }) }),

  /** Промпт — файлом с сервера: ссылка, а не сборка .md в браузере. */
  researchPromptUrl: (project: string, task: string) =>
    `/api/v2/research/${encodeURIComponent(task)}/prompt.md?project=${encodeURIComponent(project)}`,

  /** Запущено вне продукта: задача ждёт результата. Вызова модели здесь нет. */
  launchResearch: (project: string, task: string, author: string, note = '') =>
    вызов<ResearchTask>(
      `/research/${encodeURIComponent(task)}/launch?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author, note }) }),

  /** Принять результат внешнего контура материалом; ранг ему ставит сервер. */
  researchResult: (project: string, task: string, name: string, text: string, author: string) =>
    вызов<ResearchTask>(
      `/research/${encodeURIComponent(task)}/result?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ name, text, author }) }),

  /**
   * Разобрать результат исследования.
   *
   * Отдельного разбора у исследования нет: на `/v2/research/{RT}/parse`
   * сервер отвечает отказом и называет ОБЩИЙ путь загрузки — им материал и
   * разбирается, фоновой задачей (ADR-069, опрос через atomizeJobStatus).
   * Статус «разобрано» задача исследования выводит по фактам своего
   * материала сама — второго нажатия не нужно.
   */
  parseResearch: (
    project: string,
    material: string,
    intent = 'разбери по сущностям',
    author = 'инженер',
  ) =>
    вызов<AtomizeJob>(`/intake/atomize?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ material, intent, author, background: true }) }),

  /**
   * Подтвердить источники названных фактов результата. До подтверждения
   * материал сомнителен, а факты не приняты: поднимает их сервер.
   */
  confirmSources: (project: string, task: string, facts: string[], author: string) =>
    вызов<ResearchTask>(
      `/research/${encodeURIComponent(task)}/sources?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ facts, author }) }),

  /** Следующий цикл по тому же месту: вопросы по классам, где пусто. */
  nextResearch: (project: string, task: string, author: string, questions: string[] = []) =>
    вызов<ResearchTask>(
      `/research/${encodeURIComponent(task)}/next?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author, questions }) }),

  /**
   * Проверить документ против поля. Не правит НИЧЕГО: версии документа,
   * версии сущностей и диспозиции фактов остаются прежними, а каждая
   * проверка заводит свой отчёт.
   */
  verifyDocument: (project: string, document: string, author: string, baseline?: string) =>
    вызов<VerificationReport>(
      `/documents/${encodeURIComponent(document)}/verify?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author, baseline }) }),

  /** Отчёты документа: история расхождения, а не последний снимок. */
  verification: (project: string, document: string) =>
    вызов<{ document: string; items: VerificationReport[] }>(
      `/documents/${encodeURIComponent(document)}/verification?project=${encodeURIComponent(project)}`),

  verificationReport: (project: string, code: string) =>
    вызов<VerificationReport>(
      `/verification/${encodeURIComponent(code)}?project=${encodeURIComponent(project)}`),

  /** Закрытие — решение человека, а не срок давности: причина обязательна. */
  closeVerification: (project: string, code: string, author: string, reason: string) =>
    вызов<VerificationReport>(
      `/verification/${encodeURIComponent(code)}/close?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ author, reason }) }),

  /**
   * Находка → замечание обзора: возврат идёт в сцену РАЗДЕЛА, где находка
   * сидит. Сцену, точку и род замечания сервер выводит сам, если их не
   * назвали.
   */
  verificationFinding: (
    project: string,
    code: string,
    n: number,
    тело: { author: string; returns_to_scene?: string; gate?: string; kind?: string },
  ) =>
    вызов<Finding & { verification: string; item: number }>(
      `/verification/${encodeURIComponent(code)}/items/${n}/finding` +
      `?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify(тело) }),

  /**
   * Слить тему в другую: ИИ предлагает тождество связью `same_as`, сливает
   * человек — поэтому автор обязателен. В ответе ГОЛОВА цепочки: адрес, по
   * которому теперь читаются факты обеих.
   */
  mergeTopic: (project: string, topic: string, into: string, author: string, reason = '') =>
    вызов<{
      id: string; label: string; scene: string | null; resolved_to: string | null; facts: number
      merged: string; merged_into: string
    }>(
      `/topics/${encodeURIComponent(topic)}/merge?project=${encodeURIComponent(project)}`,
      { method: 'POST', body: JSON.stringify({ into, author, reason }) }),
}
