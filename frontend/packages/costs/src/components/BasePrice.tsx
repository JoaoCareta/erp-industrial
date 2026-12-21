import React, { useState } from "react";
import { centsDecimal, moneyText, moneyValue } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, saveBasePrice, type CostedProduct } from "../api";
import { formText } from "@erp/shared/ui/forms";
import { asUnits, limitRefusal } from "../domain/pricing";

type Status = { ok: boolean; text: string } | null;

/**
 * Preço base por unidade, sugerido em Vendas em todo canal que não tem preço de referência próprio. Em branco apaga.
 */
export function BasePrice({ product }: Readonly<{ product: CostedProduct }>) {
  const api = useApi();
  const read = useRead<{ price: number | null }>(api, costPaths.basePrice(product.productId));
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
    if (cents === 0) return setStatus({ ok: false, text: "Informe um preço maior que zero." });
    if (text !== "" && cents === null) return setStatus({ ok: false, text: limitRefusal(false) });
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
      // Mudar o valor começa outra ação: a recusa e a marca do campo saem, como no editor do canal.
      onChange={() => setStatus(null)}
      onSubmit={(e) => {
        e.preventDefault();
        void save(e.currentTarget);
      }}
    >
      <fieldset disabled={busy}>
        <legend>Preço de venda base</legend>
        <div className="row pricing-fields">
          <label>
            Preço base por unidade (R$)
            <AmountInput
              name="base"
              aria-invalid={status?.ok === false}
              defaultValue={saved === null ? "" : moneyText(centsDecimal(saved))}
            />
          </label>
          <button type="submit">Salvar preço base</button>
        </div>
        <p>Em Vendas, o preço unitário já vem com este valor nos canais sem preço de referência próprio.</p>
      </fieldset>
      {status && (status.ok ? <output>{status.text}</output> : <p role="alert">{status.text}</p>)}
    </form>
  );
}
