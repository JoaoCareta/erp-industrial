import React, { useState } from "react";
import { INT_MAX } from "@erp/shared/commands/intent";
import { parsePositiveDecimal } from "@erp/shared/domain/decimal";
import type { MaterialUse, ReportData } from "../domain/execution";

type Props = {
  materials: MaterialUse[];
  available: string;
  save: (quantity: number, consumption: ReportData["consumption"], lost: number) => void;
};

/** Peças concluídas e perdidas na etapa e, opcionalmente, o material consumido da reserva da OS. */
export function ReportForm({ materials, available, save }: Readonly<Props>) {
  const [pieces, setPieces] = useState("");
  const [losses, setLosses] = useState("");
  // Guarda o item da própria OS: o texto do <select> só é comparado, nunca copiado para o apontamento.
  const [material, setMaterial] = useState<MaterialUse | undefined>();
  const [amount, setAmount] = useState("");
  const [error, setError] = useState("");
  const max = Math.min(Number(available), INT_MAX);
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
    if (decimal === null) return setError("Informe um consumo positivo com até seis casas decimais.");
    save(quantity, { materialId: material.materialId, quantity: decimal }, lost);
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
          Material consumido{" "}
          <select
            value={material?.materialId ?? ""}
            onChange={(e) => {
              setMaterial(materials.find((m) => m.materialId === e.target.value));
              setAmount("");
            }}
          >
            <option value="">Sem consumo de material</option>
            {materials
              .filter((m) => m.remaining !== "0")
              .map((m) => (
                <option key={m.materialId} value={m.materialId}>
                  {m.name}
                </option>
              ))}
          </select>
        </label>
      )}
      {material && (
        <label className="work-amount">
          Quantidade consumida{" "}
          <span>
            <input
              type="text"
              inputMode="decimal"
              required
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              aria-label="Quantidade consumida"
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
