import React, { useEffect, useState } from "react";
import { useApi } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { loadCatalog, removeItem, saveItem } from "../api";
import type { Catalog, FormKind, Item, ItemValue, Kind, PhotoChange } from "../domain/catalog";
import { CatalogPanel } from "./CatalogPanel";

type Props = {
  initialKind: FormKind;
  /** Chamado depois de cada gravação aceita, para a tela que abriu o cadastro reler o que mostra. */
  onSaved: (item: Item) => void;
  /** Chamado depois de uma exclusão aceita, pelo mesmo motivo. */
  onRemoved?: () => void;
  close: () => void;
};

/** O formulário de cadastros da Engenharia, aberto fora dela (no Estoque, por exemplo). */
export function CatalogRegistration({ initialKind, onSaved, onRemoved, close }: Readonly<Props>) {
  const api = useApi();
  const [all, setAll] = useState<Catalog | "error" | null>(null);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let current = true;
    loadCatalog(api).then(
      (catalog) => current && setAll(catalog),
      () => current && setAll("error"),
    );
    return () => {
      current = false;
    };
  }, [api, attempt]);
  if (all === null) return <output>Carregando cadastros…</output>;
  if (all === "error")
    return <ReadError retry={() => setAttempt((n) => n + 1)} message="Não foi possível carregar os cadastros." />;
  const save = async (kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }) => {
    const saved = await saveItem(api, kind, id, value);
    onSaved(saved);
    // A lista de itens do painel é atualizada sem derrubar a mensagem de confirmação.
    loadCatalog(api).then(setAll, () => undefined);
    return saved;
  };
  const remove = async (kind: Kind, id: string) => {
    await removeItem(api, kind, id);
    onRemoved?.();
    loadCatalog(api).then(setAll, () => undefined);
  };
  return <CatalogPanel all={all} initialKind={initialKind} save={save} remove={remove} close={close} />;
}
