import React, { useEffect, useRef, useState } from "react";
import { usePermission } from "@erp/shared/session/PlantSession";
import { moves } from "@erp/shared/ui/motion";
import { itemPhotoPath } from "../api";
import "../engineering.css";
import {
  blankValue,
  formKinds,
  formLabels,
  itemsOf,
  storedKind,
  withClassification,
  type Catalog,
  type FormKind,
  type Item,
  type ItemSubmission,
  type ItemValue,
  type Kind,
  type PhotoChange,
} from "../domain/catalog";
import { ActiveCheckbox, ReferenceSelects } from "./CatalogFields";
import { DimensionSelect } from "./DimensionSelect";
import { ItemPhotoField } from "./ItemPhotoField";
import { useMaterialPrice } from "./MaterialPriceField";
import { CatalogList } from "./CatalogList";
import { PanelActions } from "./PanelActions";
import { SaveFeedback, useSaveFeedback } from "./saveFeedback";
import { CodeInput, TextInput } from "./TextInput";

/** O cadastro aceito, já com o preço: o tipo escolhido, se é novo e o texto da confirmação. */
export type Saved = { item: Item; kind: FormKind; created: boolean; text: string };

type Props = {
  all: Catalog;
  initialKind: FormKind;
  /** Grava o item; a promessa rejeitada traz a mensagem do servidor, mostrada no próprio painel. */
  save: (kind: Kind, id: string, value: ItemSubmission) => Promise<Item>;
  /** Exclui de vez um cadastro sem uso; o servidor recusa o que já está em ficha, estoque ou outro registro. */
  remove: (kind: Kind, id: string) => Promise<void>;
  /** Depois do cadastro aceito por inteiro. Se quem abriu fechar o painel aqui, a confirmação aparece lá. */
  saved?: (saved: Saved) => void;
  close: () => void;
};

function KindSelect({ kind, choose }: Readonly<{ kind: FormKind; choose: (next: FormKind) => void }>) {
  return (
    <label>
      Tipo{" "}
      <select value={kind} onChange={(e) => choose(e.target.value as FormKind)}>
        {formKinds.map((k) => (
          <option key={k} value={k}>
            {formLabels[k]}
          </option>
        ))}
      </select>
    </label>
  );
}

/** Leva a tela ao alto do painel, com o foco no primeiro [field] dele. */
function showPanel(panel: HTMLElement | null, field: "select" | "input") {
  panel?.scrollIntoView({ behavior: moves() ? "smooth" : "auto", block: "start" });
  panel?.querySelector(field)?.focus({ preventScroll: true });
}

/** Cadastros de categorias, unidades, matérias-primas, produtos intermediários, produtos e peças. */
export function CatalogPanel({ all, initialKind, save, remove, saved, close }: Readonly<Props>) {
  const canEdit = usePermission("engineering.edit");
  const [kind, setKind] = useState<FormKind>(initialKind);
  const [value, setValue] = useState<ItemValue>(blankValue);
  const [id, setId] = useState("");
  // A do momento em que a edição começou: a releitura da lista no meio não a troca (ADR 0043).
  const [revision, setRevision] = useState<number>();
  const [query, setQuery] = useState("");
  const [photo, setPhoto] = useState<PhotoChange>();
  // A chave remonta o campo de foto, descartando leitura e erro do arquivo anterior.
  const [photoEditor, setPhotoEditor] = useState(0);
  const { feedback, saving, send, clear } = useSaveFeedback();
  const stored = storedKind(kind);
  const editing = all[stored].find((i) => i.id === id);
  const unitCode = all.unit.find((u) => u.id === value.unitId)?.value.code;
  const price = useMaterialPrice(kind, unitCode, editing);
  const panel = useRef<HTMLElement>(null);
  // Aberto por um botão longe do topo (Cadastrar peça na composição), a tela vai até o painel.
  useEffect(() => showPanel(panel.current, "select"), []);
  /** Esquece o que era do item anterior: foto escolhida, preço digitado e a mensagem do último envio. */
  const forget = () => {
    clear();
    price.clear();
    setPhoto(undefined);
    setPhotoEditor((previous) => previous + 1);
  };
  const reset = () => {
    forget();
    setValue(blankValue());
    setId("");
    setRevision(undefined);
    setQuery("");
  };
  const removeEditing = (item: Item) =>
    send(remove(stored, item.id), "Cadastro excluído: " + item.value.code + " · " + item.value.name, reset);
  return (
    <section className="catalog-panel" ref={panel}>
      <h2>Cadastros</h2>
      <form
        onChange={clear}
        onSubmit={(e) => {
          e.preventDefault();
          const classified = withClassification(kind, value);
          const done = (editing ? "Alterações salvas: " : "Cadastro salvo: ") + value.code + " · " + value.name;
          const body = photo === undefined ? classified : { ...classified, photo };
          const recorded = price.check().then(() => save(stored, id, { ...body, revision }));
          send(
            recorded.then(async (item) => ({ item, note: await price.save(item, reset) })),
            ({ note }) => done + note,
            (text, { item }) => {
              reset();
              saved?.({ item, kind, created: !editing, text });
            },
          );
        }}
      >
        <KindSelect
          kind={kind}
          choose={(next) => {
            setKind(next);
            // Entre matéria-prima e produto intermediário o cadastro em edição é o mesmo: trocar o tipo só reclassifica.
            if (!(editing && storedKind(next) === "material" && stored === "material")) reset();
          }}
        />
        {canEdit && (
          <>
            <CodeInput value={value.code} feedback={feedback} set={(code) => setValue({ ...value, code })} />
            <TextInput label="Descrição" value={value.name} max={160} set={(name) => setValue({ ...value, name })} />
            {kind === "unit" && (
              <DimensionSelect value={value.dimension} set={(dimension) => setValue({ ...value, dimension })} />
            )}
            {stored === "material" && (
              <ReferenceSelects all={all} value={value} set={setValue} saveUnit={(unit) => save("unit", "", unit)} />
            )}
            {price.field}
            {(stored === "material" || stored === "product") && (
              <ItemPhotoField
                key={photoEditor}
                path={id ? itemPhotoPath(stored, id) : null}
                change={photo}
                onChange={setPhoto}
              />
            )}
            <ActiveCheckbox value={value} set={setValue} />
            {editing && (
              <p className="catalog-editing">
                <output>
                  Editando {editing.value.code} · {editing.value.name}.
                </output>
              </p>
            )}
            <PanelActions
              item={editing}
              kind={kind}
              disabled={saving}
              remove={removeEditing}
              reset={reset}
              close={close}
            />
            <SaveFeedback feedback={feedback} />
          </>
        )}
      </form>
      <CatalogList
        items={itemsOf(all, kind)}
        units={stored === "material" ? all.unit : undefined}
        label={formLabels[kind]}
        selected={id}
        query={query}
        setQuery={setQuery}
        open={(i) => {
          forget();
          setId(i.id);
          setRevision(i.revision);
          setValue(i.value);
          // O item clicado no fim da lista abre no formulário, que fica no alto.
          showPanel(panel.current, "input");
        }}
      />
    </section>
  );
}
