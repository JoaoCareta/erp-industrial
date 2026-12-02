import React, { useState } from "react";
import { parsePositiveDecimal } from "../../shared/domain/decimal";
import type { MaterialUse, ReportData } from "../domain/execution";

type Props = {
  materials: MaterialUse[];
  available: string;
  save: (quantity: number, consumption: ReportData["consumption"]) => void;
};

/** Peças concluídas na etapa e, opcionalmente, o material consumido da reserva da OS. */
export function ReportForm({ materials, available, save }: Props) {
  const [pieces, setPieces] = useState("");
  const [materialId, setMaterial] = useState("");
  const [amount, setAmount] = useState("");
  const [error, warn] = useState("");
  const material = materials.find((m) => m.materialId === materialId);
  const max = Math.min(Number(available), 2147483647);
  function submit(e: React.FormEvent) {
    e.preventDefault();
    const quantity = Number(pieces);
    if (!Number.isInteger(quantity) || quantity < 1 || quantity > max)
      return warn("Informe uma quantidade inteira dentro do saldo da etapa.");
    if (!material) return save(quantity, null);
    const decimal = parsePositiveDecimal(amount);
    if (decimal === null) return warn("Informe um consumo positivo com até seis casas decimais.");
    save(quantity, { materialId, quantity: decimal });
  }
  return (
    <form className="report-form" onSubmit={submit}>
      <label>
        Quantidade de peças
        <input
          type="number"
          required
          min="1"
          step="1"
          max={max}
          value={pieces}
          onChange={(e) => setPieces(e.target.value)}
        />
      </label>
      {materials.length > 0 && (
        <label>
          Material consumido
          <select
            value={materialId}
            onChange={(e) => {
              setMaterial(e.target.value);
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
          Quantidade consumida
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
