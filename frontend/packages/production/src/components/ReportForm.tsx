import React, { useState } from "react";
import { INT_MAX } from "@erp/shared/commands/intent";
import { decimalRefusal, parsePositiveDecimal } from "@erp/shared/domain/decimal";
import type { MaterialUse, ReportData } from "../domain/execution";

/** Rótulos do material do apontamento: nenhum automático, alguns (a OS antiga com material de etapa) ou todos. */
const labels = [
  ["Material consumido", "Sem consumo de material"],
  ["Material consumido ou ajuste", "Sem consumo nem ajuste de material"],
  ["Ajuste de material (sobra ou perda)", "Sem ajuste de material"],
];

type Props = {
  materials: MaterialUse[];
  available: string;
  save: (quantity: number, consumption: ReportData["consumption"], lost: number) => void;
};

/**
 * Peças concluídas e perdidas na etapa e, opcionalmente, o ajuste de material sobre a baixa automática (composição, 7.3):
 * a perda sai a mais, a sobra sai a menos. A OS sem baixa automática (antiga, ou de produto ainda sem ficha por peça)
 * mantém o consumo informado de antes: só o material ainda reservado, e nada sai se o operador não informar.
 */
export function ReportForm({ materials, available, save }: Readonly<Props>) {
  const [pieces, setPieces] = useState("");
  const [losses, setLosses] = useState("");
  // Guarda o item da própria OS: o texto do <select> só é comparado, nunca copiado para o apontamento.
  const [material, setMaterial] = useState<MaterialUse | undefined>();
  const [amount, setAmount] = useState("");
  const [kind, setKind] = useState<"perda" | "sobra">("perda");
  const [error, setError] = useState("");
  const max = Math.min(Number(available), INT_MAX);
  // O material sem baixa automática (`automatic` ausente: a OS antiga, fora o material das etapas) recebe o consumo informado,
  // sem sobra a descontar; o automático recebe o ajuste. A OS antiga com material de etapa mistura os dois (decisão A).
  const isAutomatic = (m: MaterialUse) => m.automatic !== undefined;
  const automaticCount = materials.filter(isAutomatic).length;
  const offered = materials.filter((m) => isAutomatic(m) || m.remaining !== "0");
  const automatic = material !== undefined && isAutomatic(material);
  const amountLabel = automatic ? "Quantidade do ajuste" : "Quantidade consumida";
  const [selectLabel, noneLabel] = labels[Math.sign(automaticCount) + Number(automaticCount === materials.length)];
  function submit(e: React.FormEvent) {
    e.preventDefault();
    const quantity = Number(pieces || 0);
    const lost = Number(losses || 0);
    if (![quantity, lost].every((n) => Number.isInteger(n) && n >= 0) || quantity + lost < 1 || quantity + lost > max)
      return setError(
        "Informe peças concluídas ou perdidas como quantidade inteira, somando até " + max + " (saldo da etapa).",
      );
    if (!material) return save(quantity, null, lost);
    const decimal = parsePositiveDecimal(amount);
    if (decimal === null)
      return setError(
        decimalRefusal(
          amount,
          "Informe " + (automatic ? "um ajuste" : "um consumo") + " positivo com até duas casas decimais.",
        ),
      );
    save(quantity, { materialId: material.materialId, quantity: kind === "sobra" ? "-" + decimal : decimal }, lost);
  }
  return (
    <form className="report-form" onSubmit={submit}>
      <label>
        Peças concluídas{" "}
        <input type="number" min="0" step="1" max={max} value={pieces} onChange={(e) => setPieces(e.target.value)} />
      </label>
      <label>
        Peças perdidas{" "}
        <input type="number" min="0" step="1" max={max} value={losses} onChange={(e) => setLosses(e.target.value)} />
      </label>
      {materials.length > 0 && (
        <label>
          {selectLabel}{" "}
          <select
            value={material?.materialId ?? ""}
            onChange={(e) => {
              setMaterial(materials.find((m) => m.materialId === e.target.value));
              setAmount("");
            }}
          >
            <option value="">{noneLabel}</option>
            {offered.map((m) => (
              <option key={m.materialId} value={m.materialId}>
                {m.name}
              </option>
            ))}
          </select>
        </label>
      )}
      {material && automatic && (
        <label>
          Tipo do ajuste{" "}
          <select value={kind} onChange={(e) => setKind(e.target.value === "sobra" ? "sobra" : "perda")}>
            <option value="perda">Perda (sai a mais)</option>
            <option value="sobra">Sobra (sai a menos)</option>
          </select>
        </label>
      )}
      {material && (
        <label className="work-amount">
          {amountLabel}{" "}
          <span>
            <input
              type="text"
              inputMode="decimal"
              required
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              aria-label={amountLabel}
            />{" "}
            {material.unitCode}
          </span>
        </label>
      )}
      {error && <p role="alert">{error}</p>}
      <button type="submit">Registrar apontamento</button>
    </form>
  );
}
