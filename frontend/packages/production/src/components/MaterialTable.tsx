import React, { useId, useState, type ReactNode } from "react";
import { displayQuantity } from "@erp/shared/format/quantity";
import { aligned, some } from "../domain/aligned";
import type { MaterialUse } from "../domain/execution";

/** Um material: os números da linha e, em "Ver conta", de onde eles saem ([account]) e a nota do arredondamento. */
export type MaterialLine = {
  id: string;
  name: string;
  cells: ReactNode[];
  account: [string, string][];
  note?: string;
  /** O que as peças do estoque poupam: sem isto na linha, o necessário menos o disponível não dá a falta. */
  spared?: string;
  unitCode: string;
};

/** Até este tamanho, o número e a unidade ficam na mesma linha; a unidade mais comprida quebra, em vez de sair do cartão. */
const SHORT_UNIT = 8;

/** A falta em destaque; o zero, número comum. */
export function Short({ quantity, text }: Readonly<{ quantity: string; text: string }>) {
  return some(quantity) ? <strong className="is-short">{text}</strong> : text;
}

function Line({ line, columns }: Readonly<{ line: MaterialLine; columns: string[] }>) {
  const [open, setOpen] = useState(false);
  const accountId = useId();
  return (
    <>
      <tr data-long-unit={line.unitCode.length > SHORT_UNIT || undefined}>
        <td data-label="Material">
          <span className="material-name">{line.name}</span>
          {line.spared && <small>Poupado pelas peças do estoque: {line.spared}</small>}
          {(line.account.length > 0 || line.note) && (
            <button
              type="button"
              aria-expanded={open}
              aria-controls={open ? accountId : undefined}
              aria-label={"Ver conta de " + line.name}
              onClick={() => setOpen(!open)}
            >
              Ver conta
            </button>
          )}
        </td>
        {line.cells.map((cell, i) => (
          <td key={columns[i]} data-label={columns[i]}>
            {cell}
          </td>
        ))}
      </tr>
      {open && (
        <tr id={accountId} className="material-account">
          <td colSpan={columns.length + 1}>
            <dl>
              {line.account.map(([label, value]) => (
                <div key={label}>
                  <dt>{label}</dt>
                  <dd>{value}</dd>
                </div>
              ))}
            </dl>
            {line.note && <p>{line.note}</p>}
          </td>
        </tr>
      )}
    </>
  );
}

/** Uma linha por material, com o resto da conta a um clique; no celular vira lista rotulada, como as outras tabelas. */
export function MaterialTable({ columns, lines }: Readonly<{ columns: string[]; lines: MaterialLine[] }>) {
  return (
    <div className="shift-table-scroll">
      <table className="shift-table material-table" aria-label="Situação dos materiais">
        <thead>
          <tr>
            {["Material", ...columns].map((label) => (
              <th scope="col" key={label}>
                {label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {lines.map((line) => (
            <Line key={line.id} line={line} columns={columns} />
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** O fim do material na OS encerrada: a perda do encerramento e o que voltou ao estoque. */
type ClosedTotals = { loss: string; returned: string };

/** Um material reservado; [perKit] e [unit] só na OS, e [closed] só na encerrada. */
export type UsedMaterial = {
  material: MaterialUse;
  perKit?: string;
  unit?: string;
  closed?: ClosedTotals;
  rounding?: string;
};

type Text = (quantity: string) => string;

/**
 * De onde saem os números da linha: por unidade, a reserva inicial (a encerrada a tem na linha), a baixa automática e o que saiu
 * na chegada das peças.
 */
function accountOf({ material: m, perKit, unit = "unidade", closed }: UsedMaterial, text: Text): [string, string][] {
  const automatic: [string, string][] = some(m.automatic)
    ? [
        ["Baixa automática", text(m.automatic ?? "0")],
        ["Ajustes (sobra ou perda)", text(m.adjusted ?? m.consumed)],
      ]
    : [];
  const { arrival = "0" } = m;
  return [
    ...(perKit ? [["Por " + unit, displayQuantity(perKit, m.unitCode)] satisfies [string, string]] : []),
    ...(closed ? [] : [["Reserva inicial", text(m.initial)] satisfies [string, string]]),
    ...automatic,
    ...(some(arrival) ? [["Saída na chegada das peças", text(arrival)] satisfies [string, string]] : []),
  ];
}

function usedLine(used: UsedMaterial, withShortage: boolean): MaterialLine {
  const { material: m, closed, rounding } = used;
  const { shortage = "0" } = m;
  const text = aligned(
    [m.initial, m.consumed, m.remaining, m.automatic, m.adjusted, shortage, m.arrival, closed?.loss, closed?.returned],
    m.unitCode,
  );
  const cells = closed
    ? [m.initial, m.consumed, closed.loss, closed.returned].map(text)
    : [
        text(m.consumed),
        text(m.remaining),
        ...(withShortage ? [<Short key="short" quantity={shortage} text={text(shortage)} />] : []),
      ];
  return {
    id: m.materialId,
    name: m.name,
    cells,
    account: accountOf(used, text),
    note: rounding,
    unitCode: m.unitCode,
  };
}

const closedColumns = ["Reserva inicial", "Consumo apontado", "Perda no encerramento", "Devolvido ao estoque"];

/**
 * Os materiais reservados da OS: o consumo, a reserva que resta e, na liberada com falta, o que falta; na encerrada, o fim de
 * cada um.
 */
export function UsedMaterials({ lines }: Readonly<{ lines: UsedMaterial[] }>) {
  const withShortage = lines.some(({ material }) => some(material.shortage));
  const running = ["Consumo apontado", "Reserva restante", ...(withShortage ? ["Falta"] : [])];
  return (
    <MaterialTable
      columns={lines.some(({ closed }) => closed) ? closedColumns : running}
      lines={lines.map((line) => usedLine(line, withShortage))}
    />
  );
}
