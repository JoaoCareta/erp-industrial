import React, { useState } from "react";
import { moneyValue } from "@erp/shared/format/money";
import { useAllowed, useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { saveMaterialPrice } from "../api";
import type { FormKind, Item } from "../domain/catalog";

/**
 * Preço por unidade da matéria-prima no cadastro, opcional e só para quem registra compras na fábrica inteira e vê os
 * preços. Vale para a fábrica em uso: é gravado em Compras logo depois do cadastro; em branco, o preço lá não muda.
 */
export function useMaterialPrice(kind: FormKind, unitCode: string | undefined) {
  const api = useApi();
  const canPrice = useAllowed("purchases.write.unit", "purchases.write");
  const [price, setPrice] = useState("");
  const shown = kind === "material" && canPrice;
  const field = shown && (
    <label>
      Preço por unidade (R$ por {unitCode ?? "unidade"})
      <AmountInput value={price} onValue={setPrice} />
    </label>
  );
  /** Se Compras recusar, o cadastro já está salvo: [restart] recomeça o painel e o aviso manda informar o preço lá. */
  const save = async (item: Item, restart: () => void) => {
    if (!shown || price === "") return;
    try {
      await saveMaterialPrice(api, item.id, moneyValue(price));
    } catch (error) {
      restart();
      const reason = (error as Error).message;
      throw new Error("Cadastro salvo, mas o preço não foi gravado: " + reason + ". Informe o preço em Compras.", {
        cause: error,
      });
    }
  };
  return { field, save, clear: () => setPrice("") };
}
