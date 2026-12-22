import React, { useEffect, useState } from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import { loadCatalog, removeItem, saveItem } from "../api";
import type { Catalog, FormKind, Item, ItemValue, Kind, PhotoChange } from "../domain/catalog";
import { CatalogPanel } from "./CatalogPanel";

type Props = {
  initialKind: FormKind;
  /** O cadastro aceito e a confirmação, que a tela que o abriu mostra ao fechar o painel. */
  onSaved: (item: Item, text: string) => void;
  /** Chamado depois de cada gravação ou exclusão aceita, para a tela que abriu o cadastro reler o que mostra. */
  onChanged: () => void;
  close: () => void;
};

/** O formulário de cadastros da Engenharia, aberto fora dela (no Estoque, por exemplo). */
export function CatalogRegistration({ initialKind, onSaved, onChanged, close }: Readonly<Props>) {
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
  if (all === null) return <Loading>Carregando cadastros…</Loading>;
  if (all === "error")
    return <ReadError retry={() => setAttempt((n) => n + 1)} message="Não foi possível carregar os cadastros." />;
  // A lista de itens do painel é atualizada sem derrubar a mensagem de confirmação.
  const reread = () => {
    onChanged();
    loadCatalog(api).then(setAll, () => undefined);
  };
  const save = async (kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }) => {
    const saved = await saveItem(api, kind, id, value);
    reread();
    return saved;
  };
  const remove = async (kind: Kind, id: string) => {
    await removeItem(api, kind, id);
    reread();
  };
  return (
    <CatalogPanel
      all={all}
      initialKind={initialKind}
      save={save}
      remove={remove}
      saved={({ item, text }) => onSaved(item, text)}
      close={close}
    />
  );
}
