import React, { useState } from "react";
import { priceSavedText } from "@erp/shared/domain/priceInUse";
import { aboveUnitPrice, currency, moneyValue, UNIT_PRICE_CENTS } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { itemVersionsPath, saveMaterialPrice } from "../api";
import type { FormKind, Item } from "../domain/catalog";

/**
 * Preço por unidade da matéria-prima no cadastro, opcional e só para quem registra compras na fábrica inteira e vê os
 * preços. Vale para a fábrica em uso: é gravado em Compras logo depois do cadastro; em branco, o preço lá não muda.
 * O subproduto em edição ([editing]) com ficha publicada tem o custo calculado pela ficha: no lugar do campo, um aviso, mesmo que a
 * tela o reclassifique como matéria-prima antes de salvar.
 */
export function useMaterialPrice(kind: FormKind, unitCode: string | undefined, editing?: Item) {
  const api = useApi();
  const canPrice = useAllowed("purchases.write.unit", "purchases.write");
  const [price, setPrice] = useState("");
  const [refused, setRefused] = useState(false);
  const typed = (text: string) => {
    setPrice(text);
    setRefused(false);
  };
  const subproduct = editing?.value.isSubproduct ? editing.id : null;
  const versions = useRead<number[]>(api, subproduct && itemVersionsPath("subproducts", subproduct));
  const calculated = Array.isArray(versions.value) && versions.value.length > 0;
  const shown = kind === "material" && canPrice;
  const notice = calculated && (
    <p>O custo deste subproduto é calculado pela ficha publicada; ele não aceita preço digitado.</p>
  );
  const field =
    notice ||
    (shown && (
      <label>
        Preço por unidade (R$ por {unitCode ?? "unidade"})
        <AmountInput value={price} onValue={typed} aria-invalid={refused} />
      </label>
    ));
  /**
   * Devolve o que acrescentar ao aviso do cadastro: nada sem preço, ou se o preço passou a valer ou se a compra continua
   * valendo. Se Compras recusar, o cadastro já está salvo: [restart] recomeça o painel e o aviso manda informar o preço lá.
   */
  const save = async (item: Item, restart: () => void): Promise<string> => {
    if (!shown || price === "") return "";
    try {
      return ". " + priceSavedText(await saveMaterialPrice(api, item.id, moneyValue(price)));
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
  return { field, check, save, clear: () => typed("") };
}
