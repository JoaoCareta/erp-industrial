import React, { useState } from "react";
import { saveMaterialPrice } from "@erp/purchasing";
import type { components } from "@erp/shared/api/schema";
import { priceField, priceSavedText } from "@erp/shared/domain/priceInUse";
import { aboveUnitPrice, currency, minorUnits, moneyValue, UNIT_PRICE_CENTS } from "@erp/shared/format/money";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { useAllowed, useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { ReadError } from "@erp/shared/ui/ReadError";
import { itemVersionsPath, materialPricePath } from "../api";
import type { FormKind, Item } from "../domain/catalog";
import { Refusable } from "./Refusable";

/**
 * Preço por unidade da matéria-prima no cadastro, opcional e só para quem registra compras na fábrica inteira e vê os
 * preços. Vale para a fábrica em uso: é gravado em Compras logo depois do cadastro; em branco ou igual ao preço em uso, que
 * o campo mostra ao editar, o preço lá não muda.
 * O produto intermediário em edição ([editing]) com ficha publicada tem o custo calculado pela ficha: no lugar do campo, um aviso, mesmo que a
 * tela o reclassifique como matéria-prima antes de salvar.
 */
/** O produto intermediário em edição tem ficha publicada: o custo dele sai da ficha. */
function useCalculated(editing?: Item) {
  const intermediateProduct = editing?.value.isIntermediateProduct ? editing.id : null;
  const versions = useRead<number[]>(
    useApi(),
    intermediateProduct && itemVersionsPath("intermediate-products", intermediateProduct),
  );
  const { rows, problem } = useRows(
    versions,
    "Não foi possível conferir a ficha publicada deste produto intermediário.",
  );
  return { calculated: rows.length > 0, problem };
}

/** O preço em uso da matéria-prima em [path], como o campo o mostra (`117,10`); vazio sem caminho ou sem preço. */
function useStoredPrice(path: string | null) {
  const current = useRead<components["schemas"]["PurchaseSummary"]>(useApi(), path);
  const problem = current.value === "error" && (
    <ReadError retry={current.reload} refusal={current.refusal} message="Não foi possível carregar o preço em uso." />
  );
  return { stored: priceField(loaded(current.value)?.priceInUse), problem };
}

/** O mesmo preço escrito de outro jeito (`117,1` e `117,10`) não muda nada; vazio também não. */
const unchangedPrice = (price: string, stored: string) =>
  price === "" || (stored !== "" && minorUnits(moneyValue(price)) === minorUnits(moneyValue(stored)));

export function useMaterialPrice(kind: FormKind, unitCode: string | undefined, editing?: Item) {
  const api = useApi();
  const canPrice = useAllowed("purchases.write.unit", "purchases.write");
  const [typedPrice, setTypedPrice] = useState<string | null>(null);
  const [refused, setRefused] = useState(false);
  const typed = (text: string | null) => {
    setTypedPrice(text);
    setRefused(false);
  };
  const { calculated, problem: sheetProblem } = useCalculated(editing);
  const shown = kind === "material" && canPrice;
  const { stored, problem: priceProblem } = useStoredPrice(shown && editing ? materialPricePath(editing.id) : null);
  const price = typedPrice ?? stored;
  const notice = calculated && (
    <p>O custo deste produto intermediário é calculado pela ficha publicada; ele não aceita preço digitado.</p>
  );
  const field = notice || (
    <>
      {sheetProblem}
      {priceProblem}
      {shown && (
        <Refusable missing="">
          <label>
            Preço por unidade (R$ por {unitCode ?? "unidade"})
            <AmountInput value={price} onValue={typed} aria-invalid={refused} />
          </label>
        </Refusable>
      )}
    </>
  );
  /**
   * Devolve o que acrescentar ao aviso do cadastro: nada sem preço, ou se o preço passou a valer ou se a compra continua
   * valendo. Se Compras recusar, o cadastro já está salvo: [restart] recomeça o painel e o aviso manda informar o preço lá.
   */
  const save = async (item: Item, restart: () => void): Promise<string> => {
    if (!shown || unchangedPrice(price, stored)) return "";
    try {
      const saved = await saveMaterialPrice(api, item.id, item.value.unitId ?? "", moneyValue(price));
      return ". " + priceSavedText(saved);
    } catch (error) {
      restart();
      const reason = (error as Error).message;
      throw new Error("Cadastro salvo, mas o preço não foi gravado: " + reason + ". Informe o preço em Compras.", {
        cause: error,
      });
    }
  };
  /** O teto do servidor, conferido antes de gravar o cadastro: acima dele nada é gravado e o campo fica marcado. */
  const check = () => {
    if (!shown || price === "" || !aboveUnitPrice(moneyValue(price))) return Promise.resolve();
    setRefused(true);
    return Promise.reject(new Error("Informe o preço por unidade de até " + currency(UNIT_PRICE_CENTS) + "."));
  };
  return { field, check, save, clear: () => typed(null) };
}
