import React, { type ReactNode } from "react";
import { displayRounded } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useNavigate } from "@erp/shared/session/PlantSession";
import {
  AREAS,
  amount,
  kitDemand,
  suggestionText,
  whyLines,
  whyTitle,
  type FortnightArea,
  type FortnightItem,
  type FortnightView,
} from "../domain/fortnight";
import { TrendCell } from "./TrendCell";

type Column = {
  label: string;
  kind: "name" | "number" | "trend" | "suggestion";
  cell: (item: FortnightItem) => ReactNode;
};

type Props = {
  area: FortnightArea;
  view: FortnightView;
  /** O painel: só Livre, Tendência e Sugestão, e o nome leva ao extrato ou ao Planejamento. */
  compact?: boolean;
  /** O item com a explicação aberta, no Planejamento. */
  open: string | null;
  toggle: (id: string) => void;
};

/** "1 Bandana + 2 Kunai": o que vai em cada kit. */
const contents = (item: FortnightItem) =>
  item.lines.map((l) => displayRounded(l.quantity, 0) + " " + l.name).join(" + ");

function Suggestion({ area, item }: Readonly<{ area: FortnightArea; item: FortnightItem }>) {
  const text = suggestionText(area, item);
  return <span className={text ? "suggestion" : "suggestion suggestion-ok"}>{text ?? "Em dia"}</span>;
}

/** As colunas da área, na ordem da prévia aprovada. */
function columns(area: FortnightArea, compact: boolean, name: Column["cell"]): Column[] {
  const text = AREAS[area];
  const number = (label: string, value: (item: FortnightItem) => string | null): Column => ({
    label,
    kind: "number",
    cell: (item) => amount(item, value(item) ?? "0"),
  });
  const free = number("Livre", (item) => item.free);
  const trend: Column = { label: "Tendência", kind: "trend", cell: (item) => <TrendCell item={item} /> };
  const suggestion: Column = {
    label: "Sugestão",
    kind: "suggestion",
    cell: (item) => <Suggestion area={area} item={item} />,
  };
  const first: Column = { label: text.item, kind: "name", cell: name };
  if (compact) return [first, free, trend, suggestion];
  const held = { subproducts: "Em produção", products: "Em produção", bundles: "Em montagem" } as Partial<
    Record<FortnightArea, string>
  >;
  const heldLabel = held[area];
  return [
    first,
    number(text.outflow + " em 15 dias", (item) => item.total),
    trend,
    text.sale
      ? number("Previsto p/ 15 dias", (item) => item.forecast)
      : number("Pedido pelas fichas", (item) => item.demand),
    ...(area === "products" ? [number("Para kits", kitDemand)] : []),
    free,
    ...(heldLabel ? [number(heldLabel, (item) => item.inProduction)] : []),
    suggestion,
  ];
}

function Why({ area, item, view }: Readonly<{ area: FortnightArea; item: FortnightItem; view: FortnightView }>) {
  const navigate = useNavigate();
  return (
    <article className="fortnight-why" aria-label={"Explicação de " + item.name}>
      <h3>{whyTitle(area, item)}</h3>
      <ol>
        {whyLines(area, item, view).map((line) => (
          <li key={line}>{line}</li>
        ))}
      </ol>
      {item.unit !== null && (
        <button type="button" className="text-action" onClick={() => navigate(routes.stockMaterial(item.id))}>
          Abrir o extrato de {item.name}
        </button>
      )}
    </article>
  );
}

/** A tabela de uma área e, no Planejamento, a explicação do item clicado logo abaixo. */
export function FortnightTable({ area, view, compact = false, open, toggle }: Readonly<Props>) {
  const navigate = useNavigate();
  const items = view[area];
  const go = (item: FortnightItem) =>
    navigate(item.unit === null ? { page: "planning" } : routes.stockMaterial(item.id));
  const name = (item: FortnightItem) => (
    <>
      <button
        type="button"
        aria-expanded={compact ? undefined : open === item.id}
        onClick={() => (compact ? go(item) : toggle(item.id))}
      >
        {item.name}
      </button>
      {area === "bundles" && !compact && <small>{contents(item)}</small>}
    </>
  );
  const shown = columns(area, compact, name);
  const opened = items.find((item) => item.id === open);
  if (!items.length) return <p>Sem venda, uso nem pedido nesta quinzena.</p>;
  return (
    <>
      <div className="table-scroll">
        <table className="fortnight-table">
          <thead>
            <tr>
              {shown.map((c) => (
                <th key={c.label} scope="col" className={"fortnight-" + c.kind}>
                  {c.label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {items.map((item) => (
              <tr key={item.id}>
                {shown.map((c) => (
                  <td key={c.label} data-label={c.label} className={"fortnight-" + c.kind}>
                    {c.cell(item)}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {opened && !compact && <Why area={area} item={opened} view={view} />}
    </>
  );
}
