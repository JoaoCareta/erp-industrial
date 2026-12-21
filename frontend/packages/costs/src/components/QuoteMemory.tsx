import React from "react";
import { currency, minorUnits, money, totalCents } from "@erp/shared/format/money";
import type { Quote } from "../api";
import { missingText } from "../domain/unitCost";

/** Quantidade e minutos com vírgula e no máximo quatro casas, sem a cauda do cálculo exato. */
const amount = (value: string) => Number(value).toLocaleString("pt-BR", { maximumFractionDigits: 4 });

/**
 * Memória do custo direto por unidade. O subproduto com ficha publicada entra pelo custo calculado dela; sem ele (falta
 * preço de matéria-prima ou R$/hora de etapa), a tela diz o que falta, como faz com o material sem compra nem preço
 * digitado.
 */
export function QuoteMemory({ quote }: Readonly<{ quote: Quote }>) {
  const pending = quote.materials.filter((m) => m.amount === null);
  const unpriced = pending.filter((m) => !m.calculated).map((m) => m.name);
  const uncalculated = pending.filter((m) => m.calculated).map((m) => m.name);
  // Sem preço em uso (compra ou preço digitado) de algum material o servidor não fecha o total: mostra o que já se sabe e o que falta.
  const known = totalCents([quote.labor, quote.external, ...quote.materials.map((m) => m.amount ?? "0")]);
  return (
    <section className="quote-memory">
      <h2>Custo direto por unidade</h2>
      <strong className="price-result">{currency(quote.direct === null ? known : minorUnits(quote.direct))}</strong>
      {unpriced.length > 0 && (
        <output>
          Valor parcial, sem {unpriced.join(", ")}: esses materiais não têm compra registrada nem preço digitado. Lance
          uma compra ou informe o preço por unidade em Compras.
        </output>
      )}
      {uncalculated.length > 0 && (
        <output>
          Valor parcial, sem o custo calculado de {uncalculated.join(", ")}. {missingText(quote.missing)}
        </output>
      )}
      <ul>
        {quote.materials.map((m) => (
          <li key={m.name + "|" + m.unit}>
            {m.name} · {amount(m.quantity)} {m.unit} ×{" "}
            {m.unitCost === null ? "sem custo" : currency(minorUnits(m.unitCost))}
            {m.calculated && " (custo calculado)"} = {m.amount === null ? "pendente" : money(m.amount)}
          </li>
        ))}
        {quote.stages.map((s) => (
          <li key={s.name}>
            {s.name} · {amount(s.minutes)} min × {money(s.rate)}/h ÷ 60 = {money(s.amount)}
          </li>
        ))}
      </ul>
      <p>
        Materiais: {quote.materialTotal === null ? "pendente" : money(quote.materialTotal)} · Mão de obra:{" "}
        {money(quote.labor)} · Serviço externo: {money(quote.external)}
      </p>
      <p>Os totais somam os valores antes do arredondamento para centavos.</p>
    </section>
  );
}
