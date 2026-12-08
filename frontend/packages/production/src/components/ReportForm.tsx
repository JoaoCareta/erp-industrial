import React, { useState } from "react";
import { INT_MAX } from "@erp/shared/commands/intent";
import { parsePositiveDecimal } from "@erp/shared/domain/decimal";
import type { MaterialUse, ReportData } from "../domain/execution";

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
  // A OS antiga não tem baixa automática (`automatic` ausente): o ajuste é o consumo informado, sem sobra a descontar.
  const automatic = materials.some((m) => m.automatic !== undefined);
  const offered = automatic ? materials : materials.filter((m) => m.remaining !== "0");
  const amountLabel = automatic ? "Quantidade do ajuste" : "Quantidade consumida";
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
      return setError("Informe " + (automatic ? "um ajuste" : "um consumo") + " positivo com até seis casas decimais.");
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
          {automatic ? "Ajuste de material (sobra ou perda)" : "Material consumido"}{" "}
          <select
            value={material?.materialId ?? ""}
            onChange={(e) => {
              setMaterial(materials.find((m) => m.materialId === e.target.value));
              setAmount("");
            }}
          >
            <option value="">{automatic ? "Sem ajuste de material" : "Sem consumo de material"}</option>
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
