import React, { useState } from "react";
import { usePermission } from "@erp/shared/session/PlantSession";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import type { Item } from "../domain/catalog";

type Props = {
  /** O nome do tipo de cadastro: "Produto", "Kit", "Produto intermediário" ou "Peça". */
  label: string;
  /** O botão que cadastra outro: "Novo produto", "Nova peça". */
  create: string;
  onNew: () => void;
  items: Item[];
  value: string;
  choose: (id: string) => void;
};

/**
 * A busca do item cuja ficha se consulta e, ao lado, o botão que cadastra um novo. Apagar o texto não fecha a ficha, que pode
 * estar em edição: fora do campo, o texto volta a ser o do item aberto, também quando o cadastro dele muda ou sai.
 */
export function SheetChoice({ label, create, onNew, items, value, choose }: Readonly<Props>) {
  const canEdit = usePermission("engineering.edit");
  const [visits, setVisits] = useState(0);
  const names = items.map((i) => i.value.code + i.value.name).join();
  return (
    <div className="row pricing-fields sheet-choice">
      <div
        onBlur={(event) => {
          if (!event.currentTarget.contains(event.relatedTarget)) setVisits(visits + 1);
        }}
      >
        <ItemSearch key={visits + names} label={label} items={items} id={value} choose={choose} />
      </div>
      {canEdit && (
        <button type="button" onClick={onNew}>
          {create}
        </button>
      )}
    </div>
  );
}
