import React, { useState } from "react";
import { money, moneyText, moneyValue } from "../../shared/format/money";
import { useApi, usePermission } from "../../shared/session/PlantSession";
import { AmountInput } from "../../shared/ui/AmountInput";
import { formText } from "../../shared/ui/forms";
import { saveOpeningCost } from "../api";
import type { Balance } from "../domain/movements";

type Props = { materialId: string; balance: Balance; saved: (balance: Balance) => void };
type Status = { ok: boolean; text: string } | null;

const USE = "Custos usa este valor enquanto o material não tiver compra registrada.";

/**
 * Custo unitário do inventário inicial, só para quem vê os custos do Estoque; só o administrador altera. Aparece depois do
 * primeiro lançamento: o inventário guarda só a quantidade, e sem este custo o material fica sem preço na simulação de Custos.
 */
export function OpeningCost({ materialId, balance, saved }: Readonly<Props>) {
  const api = useApi();
  const canWrite = usePermission("admin.open");
  const [status, setStatus] = useState<Status>(null);
  const [busy, setBusy] = useState(false);
  if (!balance.showsCosts || balance.movementCount === 0) return null;
  const cost = balance.openingCost ?? null;
  const unit = balance.unitCode;
  if (!canWrite)
    return (
      <p className="opening-cost">
        Custo do inventário inicial: {cost === null ? "não informado" : money(cost) + " por " + unit}. {USE}
      </p>
    );
  async function save(form: HTMLFormElement) {
    const text = moneyValue(formText(new FormData(form), "openingCost"));
    if (text === "") return setStatus({ ok: false, text: "Informe o custo unitário." });
    setBusy(true);
    setStatus(null);
    try {
      saved(await saveOpeningCost(api, materialId, text));
      setStatus({ ok: true, text: "Custo salvo." });
    } catch (error) {
      setStatus({ ok: false, text: (error as Error).message || "Não foi possível salvar o custo." });
    } finally {
      setBusy(false);
    }
  }
  return (
    <form
      className="opening-cost"
      onSubmit={(e) => {
        e.preventDefault();
        void save(e.currentTarget);
      }}
    >
      <fieldset disabled={busy}>
        <legend>Custo do inventário inicial</legend>
        <div className="row pricing-fields">
          <label>
            Custo unitário (R$ por {unit})
            <AmountInput name="openingCost" key={cost ?? ""} defaultValue={cost === null ? "" : moneyText(cost)} />
          </label>
          <button type="submit">Salvar custo</button>
        </div>
        <p>{USE}</p>
      </fieldset>
      {status && (status.ok ? <output>{status.text}</output> : <p role="alert">{status.text}</p>)}
    </form>
  );
}
