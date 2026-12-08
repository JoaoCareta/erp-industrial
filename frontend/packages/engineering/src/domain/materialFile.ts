const HEADER = ["código", "descrição", "unidade"];

export type Reference = { id: string; value: { code: string; name: string; active: boolean; unitId?: string } };
type RecordLine = { line: number; fields: string[] };
export type Comparison = RecordLine & { result: string };

type CsvState = { line: number; start: number; fields: string[]; field: string; quoted: boolean; closed: boolean };

function quotedChar(state: CsvState, input: string, i: number): number {
  const char = input[i];
  if (char === undefined) throw new Error("Campo entre aspas incompleto na linha " + state.start);
  if (char !== '"') {
    state.field += char;
    if (char === "\n") state.line++;
    return i;
  }
  if (input[i + 1] === '"') {
    state.field += '"';
    return i + 1;
  }
  state.quoted = false;
  state.closed = true;
  return i;
}

function endField(state: CsvState, char: string | undefined, records: RecordLine[]) {
  state.fields.push(state.field.trim());
  state.field = "";
  state.closed = false;
  if (char === ",") return;
  if (state.fields.length > 1 || state.fields[0]) records.push({ line: state.start, fields: state.fields });
  state.fields = [];
  state.start = ++state.line;
}

/** Preserva a linha física inicial de cada registro, inclusive em descrições entre aspas. */
export function parseCsv(text: string): RecordLine[] {
  const records: RecordLine[] = [];
  const input = text.replace(/^\uFEFF/, "").replace(/\r\n?/g, "\n");
  const state: CsvState = { line: 1, start: 1, fields: [], field: "", quoted: false, closed: false };
  let i = 0;
  while (i <= input.length) {
    const char = input[i];
    if (state.quoted) i = quotedChar(state, input, i);
    else if (char === "," || char === "\n" || char === undefined) endField(state, char, records);
    else if (char === '"' && !state.field && !state.closed) state.quoted = true;
    else {
      if (state.closed || char === '"') throw new Error("Aspas inválidas na linha " + state.line);
      state.field += char;
    }
    i++;
  }
  return records;
}

function occurrencesByCode(rows: RecordLine[]): Map<string, number[]> {
  const occurrences = new Map<string, number[]>();
  for (const { fields, line } of rows) {
    if (fields.length !== HEADER.length) throw new Error("Esperadas três colunas na linha " + line);
    occurrences.set(fields[0], [...(occurrences.get(fields[0]) ?? []), line]);
  }
  return occurrences;
}

function catalogResult(code: string, name: string, unit: Reference, materials: Map<string, Reference>): string {
  const material = materials.get(code);
  if (!material) return "Material novo";
  if (!material.value.active) return "Material inativo";
  if (material.value.unitId !== unit.id) return "Unidade divergente";
  return material.value.name === name ? "Confere" : "Descrição divergente";
}

/** Confere cada linha do CSV contra o cadastro, sem gravar nada. */
export function compareFile(text: string, materials: Reference[], units: Reference[]): Comparison[] {
  const [header, ...rows] = parseCsv(text);
  if (header?.fields.join(",") !== HEADER.join(",") || header.fields.length !== HEADER.length) {
    throw new Error("Use o cabeçalho código,descrição,unidade");
  }
  const occurrences = occurrencesByCode(rows);
  const materialByCode = new Map(materials.map((m) => [m.value.code, m]));
  const unitByCode = new Map(units.map((u) => [u.value.code, u]));
  function classify([code, name, symbol]: string[]): string {
    if (!code)
      return materials.filter((m) => m.value.name === name).length > 1
        ? "Descrição ambígua. Informe o código"
        : "Informe o código";
    const lines = occurrences.get(code) ?? [];
    if (lines.length > 1) return "Código repetido nas linhas " + lines.join(", ");
    if (!name) return "Informe a descrição";
    if (!symbol) return "Informe a unidade";
    const unit = unitByCode.get(symbol);
    if (!unit) return "Unidade desconhecida";
    if (!unit.value.active) return "Unidade inativa";
    return catalogResult(code, name, unit, materialByCode);
  }
  return rows.map((row) => ({ ...row, result: classify(row.fields) }));
}
