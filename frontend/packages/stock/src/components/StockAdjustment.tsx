import React from "react";
import { parseDecimal } from "@erp/shared/domain/decimal";
import { displayQuantity, subtract } from "@erp/shared/format/quantity";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { EntryForm, type EntryField } from "@erp/shared/ui/EntryForm";
import type { EntryValues, Raw } from "@erp/shared/ui/entryValues";
import { adjustStock } from "../api";
import { READY, stageOf, stageOptions } from "../domain/partStages";

type Props = {
  /** O caminho do saldo em `stockPaths`. */
  path: string;
  unit: string;
  /** O físico que a tela mostra; na peça, o da etapa escolhida. */
  physical: (stage: string | null) => string | number;
  /** Só do material, que se mede com casas decimais e leva a unidade no pedido. */
  unitId?: string;
  /** Só da peça: as etapas que se contam, além da pronta. */
  stages?: string[];
  done: () => void;
};

/**
 * O ajuste do estoque pelo administrador (ADR 0055), nas quatro abas: o que o sistema tem e o que há de verdade. O pedido leva o
 * estoque atual que a pessoa viu, e o reenvio repete os dois; o servidor recusa quando ele já mudou, e a tela o relê.
 */
export function StockAdjustment({ path, unit, physical, unitId, stages, done }: Readonly<Props>) {
  const api = useApi();
  if (!usePermission("admin.open")) return null;
  const seen = (values: Raw) => values.current ?? String(physical(stageOf(values.stage)));
  const fields: EntryField[] = [
    ...(stages
      ? [{ name: "stage", label: "Etapa", options: stageOptions(stages), defaultValue: READY, kept: true }]
      : []),
    { name: "target", label: "Ajustar para (" + unit + ")", kind: unitId ? "decimal" : "integer", min: "0" },
  ];
  const unchanged = (values: Raw) => {
    const target = parseDecimal(values.target ?? "");
    if (target === null || Number(subtract(target, seen(values))) !== 0) return null;
    return { name: "target", text: "Informe um valor diferente do estoque atual." };
  };
  const body = ({ current, target, stage }: EntryValues) => {
    if (unitId) return { current: String(current), target: String(target), unitId };
    const counted = { current: Number(current), target: Number(target) };
    return stages ? { ...counted, stage: stageOf(String(stage)) } : counted;
  };
  return (
    <section className="stock-adjustment" aria-labelledby="stock-adjustment-title">
      <h2 id="stock-adjustment-title">Ajuste do estoque</h2>
      <EntryForm
        command={"stock.adjustment:" + path}
        label="Ajustar estoque"
        fields={fields}
        shown={{
          before: "target",
          label: "Estoque atual (" + unit + ")",
          value: (values) => displayQuantity(seen(values), "").trim(),
        }}
        capture={(values) => ({ ...values, current: seen(values) })}
        check={unchanged}
        confirmation="Estoque ajustado."
        submit={(key, values) => adjustStock(api, path, key, body(values))}
        done={done}
      />
    </section>
  );
}
