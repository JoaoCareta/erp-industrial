import React from "react";
import type { components } from "@erp/shared/api/schema";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { draftPreviewPath, type DraftRef } from "../api";

type Preview = components["schemas"]["KitPreview"];

// O padrão do ListFormat é a conjunção longa: "a, b e c".
const list = new Intl.ListFormat("pt-BR");
// A conta guarda os minutos com a precisão cheia; só a tela arredonda (ADR 0008).
const minutes = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 2 });

function Table({ head, rows }: Readonly<{ head: [string, string]; rows: [string, string][] }>) {
  return (
    <div className="table-scroll">
      <table>
        <thead>
          <tr>
            <th>{head[0]}</th>
            <th>{head[1]}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map(([name, value]) => (
            <tr key={name}>
              <td>{name}</td>
              <td>{value}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function Calculated({ preview }: Readonly<{ preview: Preview }>) {
  const materials = preview.materials.map((m): [string, string] => [
    m.code + " · " + m.name,
    displayQuantity(m.perKit, m.unitCode),
  ]);
  const stages = Object.entries(preview.stageMinutes).map(([step, time]): [string, string] => [
    step,
    minutes.format(Number(time)) + " min",
  ]);
  return (
    <>
      <section className="unit-cost" aria-label="Materiais do kit (calculado)">
        <h4>Materiais do kit (calculado)</h4>
        {preview.pending.length > 0 && (
          <p>Fora da conta até publicar a ficha da peça: {list.format(preview.pending)}.</p>
        )}
        <Table head={["Material", "Por kit"]} rows={materials} />
      </section>
      <section className="unit-cost" aria-label="Minutos por etapa (calculado)">
        <h4>Minutos por etapa (calculado)</h4>
        <Table head={["Etapa", "Minutos por kit"]} rows={stages} />
      </section>
    </>
  );
}

type Props = { product: string; draft: DraftRef; children?: React.ReactNode };

/**
 * O calculado do kit do rascunho salvo (composição, 4.8): os materiais com as seis casas que a OS reservaria e os minutos
 * por etapa, das peças pela ficha publicada delas e dos itens diretos. Só leitura; relê a cada revisão gravada. O custo do
 * kit ([children]) só aparece com todas as peças publicadas: com alguma pendente o servidor o recusa, e a falta já está
 * citada no calculado.
 */
export function KitPreview({ product, draft, children }: Readonly<Props>) {
  const api = useApi();
  const result = useRead<Preview>(api, draftPreviewPath(product, draft.id), draft.revision);
  const value = result.value;
  if (value === "error")
    return <ReadError retry={result.reload} message="Não foi possível calcular o kit do rascunho." />;
  if (value === null) return <StatusLine>Calculando o kit…</StatusLine>;
  return (
    <>
      <Calculated preview={value} />
      {value.pending.length === 0 && children}
    </>
  );
}
