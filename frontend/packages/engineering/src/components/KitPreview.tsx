import React from "react";
import type { components } from "@erp/shared/api/schema";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { stageName } from "@erp/shared/navigation/routes";

type Preview = components["schemas"]["KitPreview"];

// O padrão do ListFormat é a conjunção longa: "a, b e c".
const list = new Intl.ListFormat("pt-BR");
// A conta guarda os minutos com a precisão cheia; só a tela arredonda (ADR 0008).
const minutes = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 2 });

function Calculated({ preview, bundle }: Readonly<{ preview: Preview; bundle?: boolean }>) {
  const title = `Materiais do ${bundle ? "kit" : "produto"} (calculado)`;
  const materials = preview.materials.map((m) => ({
    id: m.code,
    cells: [m.code + " · " + m.name, displayQuantity(m.perKit, m.unitCode)],
  }));
  const stages = Object.entries(preview.stageMinutes).map(([step, time]) => ({
    id: step,
    cells: [stageName(step), minutes.format(Number(time)) + " min"],
  }));
  return (
    <>
      <section className="unit-cost" aria-label={title}>
        <h4>{title}</h4>
        {preview.pending.length > 0 && (
          <p>Fora da conta até publicar a ficha da peça: {list.format(preview.pending)}.</p>
        )}
        <DataTable columns={["Material", "Por unidade"]} rows={materials} />
      </section>
      <section className="unit-cost" aria-label="Minutos por etapa (calculado)">
        <h4>Minutos por etapa (calculado)</h4>
        <DataTable columns={["Etapa", "Minutos por unidade"]} rows={stages} />
      </section>
    </>
  );
}

/** [path]: o calculado do rascunho salvo, relido a cada [revision], ou o da versão publicada. */
type Props = { path: string; bundle?: boolean; revision?: number; children?: React.ReactNode };

/**
 * O calculado do produto (composição, 4.8) do rascunho salvo ou da versão publicada: os materiais com as seis casas que
 * a OS reservaria e os minutos por etapa, das peças pela ficha publicada delas e dos itens diretos. Só leitura. O custo
 * do produto ([children]) só aparece com todas as peças publicadas: com alguma pendente o servidor o recusa, e a falta
 * já está citada no calculado.
 */
export function KitPreview({ path, bundle, revision, children }: Readonly<Props>) {
  const api = useApi();
  const result = useRead<Preview>(api, path, revision);
  const value = result.value;
  if (value === "error")
    return <ReadError retry={result.reload} message={`Não foi possível calcular o ${bundle ? "kit" : "produto"}.`} />;
  if (value === null) return <StatusLine>Calculando a ficha…</StatusLine>;
  return (
    <>
      <Calculated preview={value} bundle={bundle} />
      {value.pending.length === 0 && children}
    </>
  );
}
