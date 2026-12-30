import React, { useState } from "react";
import { centsDecimal, moneyText, moneyValue } from "@erp/shared/format/money";
import type { components } from "@erp/shared/api/schema";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, saveBasePrice, type CostedProduct } from "../api";
import { formText } from "@erp/shared/ui/forms";
import { asUnits, limitRefusal } from "../domain/pricing";
import { CostField } from "./CostField";
import { focusFirst } from "./focusFirst";

type Status = { ok: boolean; text: string } | null;

/**
 * Preço base por unidade, sugerido em Vendas em todo canal que não tem preço de referência próprio. Em branco apaga.
 */
export function BasePrice({ product }: Readonly<{ product: CostedProduct }>) {
  const api = useApi();
  const read = useRead<components["schemas"]["BasePrice"]>(api, costPaths.basePrice(product.productId));
  const [status, setStatus] = useState<Status>(null);
  const [busy, setBusy] = useState(false);
  if (read.value === "error")
    return <ReadError retry={read.reload} message="Não foi possível carregar o preço base." />;
  if (!read.value) return <p>Consultando preço base…</p>;
  const saved = read.value.price;
  async function save(form: HTMLFormElement) {
    const text = moneyValue(formText(new FormData(form), "base"));
    const cents = text === "" ? null : asUnits(text);
    // O campo corta a 3ª casa: fora do formato só fica o valor acima do teto do servidor.
    const refusal = text !== "" && cents === null ? limitRefusal(false) : "";
    const base = cents === 0 ? "Informe um preço maior que zero." : refusal;
    if (base) {
      setStatus({ ok: false, text: base });
      return focusFirst(form, { base });
    }
    setBusy(true);
    setStatus(null);
    try {
      await saveBasePrice(api, product.productId, cents);
      setStatus({ ok: true, text: cents === null ? "Preço base removido." : "Preço base salvo." });
      read.reload();
    } catch (error) {
      setStatus({ ok: false, text: (error as Error).message || "Não foi possível salvar o preço base." });
    } finally {
      setBusy(false);
    }
  }
  return (
    <form
      key={String(saved)}
      className="base-price"
      noValidate
      // Mudar o valor começa outra ação: a recusa e a marca do campo saem, como no editor do canal.
      onChange={() => setStatus(null)}
      onSubmit={(e) => {
        e.preventDefault();
        void save(e.currentTarget);
      }}
    >
      <fieldset disabled={busy}>
        <legend>Preço de venda base</legend>
        <div className="cost-fields">
          <CostField
            label="Preço base por unidade (R$)"
            name="base"
            hint="Vendas já sugere este valor nos canais sem preço de referência próprio."
            error={status?.ok === false ? status.text : undefined}
            defaultValue={saved === null ? "" : moneyText(centsDecimal(saved))}
          />
          <div>
            <button type="submit" value="save">
              Salvar preço base
            </button>
          </div>
        </div>
      </fieldset>
      {status?.ok && <output>{status.text}</output>}
    </form>
  );
}
