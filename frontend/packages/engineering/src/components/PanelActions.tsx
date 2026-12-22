import React from "react";
import type { Item } from "../domain/catalog";
import { RemoveItem } from "./RemoveItem";

type ActionsProps = Omit<React.ComponentProps<typeof RemoveItem>, "item"> & {
  /** O item da lista em edição; sem ele, é um cadastro novo. */
  item: Item | undefined;
  reset: () => void;
  close: () => void;
};

/** Salvar e cancelar: editando um item da lista, cancelar só o larga; sem item aberto, volta para a tela de onde se veio. */
export function PanelActions({ item, kind, disabled, remove, reset, close }: Readonly<ActionsProps>) {
  return (
    <div className="row catalog-actions">
      <button type="submit" disabled={disabled}>
        {item ? "Salvar alterações" : "Salvar cadastro"}
      </button>
      <button type="button" onClick={item ? reset : close}>
        {item ? "Cancelar alterações" : "Cancelar cadastro"}
      </button>
      {item && <RemoveItem item={item} kind={kind} disabled={disabled} remove={remove} />}
    </div>
  );
}
