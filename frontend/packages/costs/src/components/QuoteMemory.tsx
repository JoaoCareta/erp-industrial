import React from "react";
import { currency, minorUnits, money, totalCents } from "@erp/shared/format/money";
import { stageName } from "@erp/shared/navigation/routes";
import { DataTable } from "@erp/shared/ui/DataTable";
import type { Quote } from "../api";
import { missingText } from "../domain/unitCost";

/** Quantidade e minutos com vírgula e no máximo quatro casas, sem a cauda do cálculo exato. */
const amount = (value: string) => Number(value).toLocaleString("pt-BR", { maximumFractionDigits: 4 });

/**
 * O que falta ao total: o material sem compra nem preço digitado, o que tem preço em unidade diferente da ficha e o produto
 * intermediário cuja ficha ainda não tem custo (falta preço de matéria-prima ou R$/hora de etapa).
 */
function Missing({ quote }: Readonly<{ quote: Quote }>) {
  const pending = quote.materials.filter((m) => m.amount === null);
  const direct = pending.filter((m) => !m.calculated).map((m) => m.name);
  const inOtherUnit = new Set(quote.missing.filter((m) => m.gap === "unit").map((m) => m.name));
  const mismatched = direct.filter((name) => inOtherUnit.has(name));
  const unpriced = direct.filter((name) => !inOtherUnit.has(name));
  const uncalculated = pending.filter((m) => m.calculated).map((m) => m.name);
  return (
    <>
      {unpriced.length > 0 && (
        <output>
          Valor parcial, sem {unpriced.join(", ")}: esses materiais não têm compra registrada nem preço digitado. Lance
          uma compra ou informe o preço por unidade em Compras.
        </output>
      )}
      {mismatched.length > 0 && (
        <output>
          Valor parcial, sem {mismatched.join(", ")}: o preço em Compras está em unidade diferente da ficha. Confira a
          unidade na ficha ou cadastre um material novo.
        </output>
      )}
      {uncalculated.length > 0 && (
        <output>
          Valor parcial, sem o custo calculado de {uncalculated.join(", ")}. {missingText(quote.missing)}
        </output>
      )}
    </>
  );
}

/** Sem o preço em uso de algum material o servidor não fecha o total: mostra o que já se sabe. Sem acesso aos custos, nada. */
function directCost(quote: Quote | null) {
  if (quote?.labor == null) return "—";
  const known = totalCents([quote.labor, quote.external ?? "0", ...quote.materials.map((m) => m.amount ?? "0")]);
  return currency(quote.direct === null ? known : minorUnits(quote.direct));
}

/** A mão de obra só vem nula a quem não vê os custos; aí o valor nulo não é pendência, e a tela não pede compra. */
const shown = (quote: Quote | null, value: string | null | undefined) => {
  if (quote?.labor == null) return "—";
  return value ? money(value) : "Pendente";
};

/** O custo direto por unidade e do que ele é feito, sempre à vista. [note]: o que se espera enquanto não há custo. */
export function QuoteSummary({ quote, note }: Readonly<{ quote: Quote | null; note: string }>) {
  const rows = [
    ["Materiais", quote?.materialTotal],
    ["Mão de obra", quote?.labor],
    ["Serviço externo", quote?.external],
  ] as const;
  return (
    <section className="quote-memory" aria-live="polite">
      <h2>Custo direto por unidade</h2>
      <strong className="price-result">{directCost(quote)}</strong>
      {!quote && note && <p>{note}</p>}
      {quote?.labor && <Missing quote={quote} />}
      {rows.map(([label, value]) => (
        <div className="price-row" key={label}>
          <span>{label}</span>
          <strong>{shown(quote, value)}</strong>
        </div>
      ))}
    </section>
  );
}

/** A memória da conta, uma linha por material e por etapa. */
export function QuoteLines({ quote }: Readonly<{ quote: Quote }>) {
  const pending = (text: string) => (quote.labor === null ? "—" : text);
  const materials = quote.materials.map((m) => ({
    id: "material|" + m.name + "|" + m.unit,
    cells: [
      <>
        {m.name}
        {m.calculated && <small>custo calculado da ficha</small>}
      </>,
      amount(m.quantity) + " " + m.unit,
      m.unitCost === null ? pending("Sem custo") : money(m.unitCost),
      m.amount === null ? pending("Pendente") : money(m.amount),
    ],
  }));
  const stages = quote.stages.map((s) => ({
    id: "stage|" + s.name,
    cells: [
      stageName(s.name),
      amount(s.minutes) + " min",
      s.rate === null ? "—" : money(s.rate) + "/h",
      s.amount === null ? "—" : money(s.amount),
    ],
  }));
  return (
    <section className="quote-lines">
      <h3>Como o custo foi calculado</h3>
      <DataTable
        label="Como o custo foi calculado"
        columns={["Item", "Por unidade", "Custo unitário", "Valor"]}
        rows={[...materials, ...stages]}
      />
      <p>Os totais somam os valores antes do arredondamento para centavos.</p>
    </section>
  );
}
