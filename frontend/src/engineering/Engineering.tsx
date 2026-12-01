import { LaserPlanner } from "./LaserPlanner";
import { MaterialPreview } from "./MaterialPreview";
import { ItemPhotoField, type PhotoChange } from "./ItemPhotoField";
import "./photo.css";
import React, { useEffect, useRef, useState } from "react";
import type { RequestApi, Run } from "../Workspace";
type Props = {
  api: RequestApi;
  run: Run;
  canEdit: boolean;
  canPublish: boolean;
};
const labels = {
  category: "Categoria",
  unit: "Unidade",
  material: "Material (matéria-prima ou subproduto)",
  product: "Produto",
  part: "Peça",
};
type Kind = keyof typeof labels;
type Value = {
  code: string;
  name: string;
  active: boolean;
  dimension: string;
  categoryId?: string;
  unitId?: string;
  isSubproduct?: boolean;
};
type Item = { id: string; kind: Kind; value: Value };
const blank = (): Value => ({
  code: "",
  name: "",
  active: true,
  dimension: "",
});
const kinds = Object.keys(labels) as Kind[];
type Catalog = Record<Kind, Item[]>;
const options = (items: Item[]) =>
  items
    .filter((i) => i.value.active)
    .map((i) => (
      <option key={i.id} value={i.id}>
        {i.value.name}
      </option>
    ));
export function Engineering({ api, run, canEdit, canPublish }: Props) {
  const [all, setAll] = useState<Catalog>({
    category: [],
    unit: [],
    material: [],
    product: [],
    part: [],
  });
  const [kind, setKind] = useState<Kind>("category");
  const [value, setValue] = useState<Value>(blank);
  const [id, setId] = useState("");
  const [photo, setPhoto] = useState<PhotoChange>();
  const [photoEditor, setPhotoEditor] = useState(0);
  function resetPhoto() {
    setPhoto(undefined);
    setPhotoEditor(previous => previous + 1);
  }
  const [query, filter] = useState("");
  const load = async () => {
    const lists = await Promise.all(
      kinds.map((k) => api<Item[]>("catalog/" + k)),
    );
    setAll(Object.fromEntries(kinds.map((k, i) => [k, lists[i]])) as Catalog);
  };
  const [catalogOpen, openCatalog] = useState(false);
  const [createdProduct, setCreatedProduct] = useState("");
  useEffect(() => { void run(load); }, [api]);
  const reset = () => {
    resetPhoto();
    setValue(blank());
    setId("");
  };
  const closeCatalog = () => {
    reset();
    filter("");
    openCatalog(false);
  };
  const catalog = catalogOpen && (
    <section className="catalog-panel">
      <h2>Cadastros</h2>
      <button onClick={closeCatalog}>Fechar cadastros</button>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void run(async () => {
            const saved = await api<Item>(
              "catalog/" + kind + (id ? "/" + id : ""),
              id ? "PUT" : "POST",
              photo === undefined ? value : {...value, photo},
            );
            reset();
            await load();
            if (kind === "product" && !id) {setCreatedProduct(saved.id);openCatalog(false);}
          });
        }}
      >
        <label>
          Tipo
          <select
            value={kind}
            onChange={(e) => {
              setKind(e.target.value as Kind);
              reset();
            }}
          >
            {kinds.map((k) => (
              <option key={k} value={k}>
                {labels[k]}
              </option>
            ))}
          </select>
        </label>
        {canEdit && (
          <>
            <label>
              Código
              <input
                required
                value={value.code}
                onChange={(e) => setValue({ ...value, code: e.target.value })}
              />
            </label>
            <label>
              Descrição
              <input
                required
                value={value.name}
                onChange={(e) => setValue({ ...value, name: e.target.value })}
              />
            </label>
            {kind === "unit" && (
              <label>
                Dimensão
                <input
                  required
                  value={value.dimension}
                  onChange={(e) =>
                    setValue({ ...value, dimension: e.target.value })
                  }
                />
              </label>
            )}
            {kind === "material" &&
              (["category", "unit"] as const).map((k) => (
                <label key={k}>
                  {labels[k]} de referência
                  <select
                    required
                    value={value[k === "unit" ? "unitId" : "categoryId"] || ""}
                    onChange={(e) =>
                      setValue({
                        ...value,
                        [k === "unit" ? "unitId" : "categoryId"]:
                          e.target.value,
                      })
                    }
                  >
                    <option value="">Selecione</option>
                    {options(all[k])}
                  </select>
                </label>
              ))}
            {kind === "material" && <>
              <label>Classificar como subproduto
                <input type="checkbox" checked={value.isSubproduct ?? false} aria-describedby="stock-classification-help"
                  onChange={e => setValue({ ...value, isSubproduct: e.target.checked })} />
              </label>
              <small id="stock-classification-help">Saídas intermediárias de fichas publicadas também aparecem na aba Subprodutos.</small>
            </>}
            {(kind === "material" || kind === "product") && <ItemPhotoField key={photoEditor} api={api}
              path={id ? "catalog/" + kind + "/" + id + "/photo" : null} change={photo} onChange={setPhoto}/>}
            <label>
              Ativo
              <input
                type="checkbox"
                checked={value.active}
                onChange={(e) =>
                  setValue({ ...value, active: e.target.checked })
                }
              />
            </label>
            <button type="submit">Salvar cadastro</button>
            <button type="button" onClick={reset}>
              Limpar campos
            </button>
            <button type="button" onClick={closeCatalog}>Cancelar cadastro</button>
          </>
        )}
      </form>
      <label>
        Pesquisar
        <input value={query} onChange={(e) => filter(e.target.value)} />
      </label>
      <ul>
        {all[kind]
          .filter((i) =>
            (i.value.code + " " + i.value.name)
              .toLocaleLowerCase()
              .includes(query.toLocaleLowerCase()),
          )
          .map((i) => (
            <li key={i.id}>
              <button
                aria-pressed={id === i.id}
                onClick={() => {
                  resetPhoto();
                  setId(i.id);
                  setValue(i.value);
                }}
              >
                {i.value.code} · {i.value.name}
              </button>
            </li>
          ))}
      </ul>
    </section>
  );
  return <><MaterialPreview run={run} catalogs={() => Promise.all([api<Item[]>("catalog/material"), api<Item[]>("catalog/unit")])} />
      <Sheets key={createdProduct} initialProduct={createdProduct} catalog={catalog} onCatalog={k => {setKind(k);reset();filter("");openCatalog(true)}}
        canEdit={canEdit}
        canPublish={canPublish}
        all={all}
        api={api}
        run={run}
      /></>;
}
type Piece = {
  partId: string;
  quantity: number;
  steps: string[];
  stageMinutes?: Record<string,number>;
  thicknessMm?: number;
  piecesPerPlate?: number;
  piecesPerCut?: number;
  minutesPerCut?: number;
};
function routeMinutes(piece:Piece, step:string) {
  const cut = piece.steps.find(name => /cort|laser/i.test(name)) ?? piece.steps[0];
  const capacity = piece.piecesPerPlate ? 2 * piece.piecesPerPlate : piece.piecesPerCut;
  if (step === cut && capacity && piece.minutesPerCut) return piece.quantity * piece.minutesPerCut / capacity;
  return undefined;
}
type Material = { materialId: string; quantity: number; unitId: string };
type Sheet = { pieces: Piece[]; materials: Material[]; output?: {materialId:string;unitId:string} | null };
type Snapshot = {
  version: number;
  sheet: Sheet;
  parts: Item[];
  materials: { material: Item; unit: Item }[];
  product: Item;
  output?: {materialCode:string;materialName:string;unitCode:string} | null;
};
type SheetLine = { key: number; item: Piece | Material };
type EditableSheet = { lines: SheetLine[]; output?: Sheet["output"] };
const blankPiece = (): Piece => ({ partId: "", quantity: 1, steps: [] });
const firstSheet = (): EditableSheet => ({ lines: [{ key: 1, item: blankPiece() }] });

/** The editor keeps insertion order across item types. The API groups lines by type. */
function editPublishedSheet(sheet: Sheet): EditableSheet {
  const copy = structuredClone(sheet);
  for (const piece of copy.pieces) {
    if (!piece.piecesPerPlate && piece.piecesPerCut && piece.piecesPerCut % 2 === 0)
      piece.piecesPerPlate = piece.piecesPerCut / 2;
    delete piece.piecesPerCut;
  }
  return {
    output: copy.output,
    lines: [...copy.pieces, ...copy.materials].map((item, index) => ({ key: index + 1, item })),
  };
}

function toSheet(editor: EditableSheet): Sheet {
  const sheet: Sheet = { pieces: [], materials: [], output: editor.output };
  for (const { item } of editor.lines) {
    if ("partId" in item) sheet.pieces.push(item);
    else sheet.materials.push(item);
  }
  return sheet;
}
function Sheets({
  all, initialProduct, catalog, onCatalog,
  api,
  run,
  canEdit,
  canPublish,
}: Props & { all: Catalog; initialProduct: string; catalog: React.ReactNode; onCatalog: (kind: Kind) => void }) {
  const [product, setProduct] = useState(initialProduct);
  const [sheet, setSheet] = useState<EditableSheet | null>(() => initialProduct ? firstSheet() : null);
  const focusLine = useRef<number | null>(null);
  const [draft, setDraft] = useState<{
    id: string;
    revision: number;
    saved: EditableSheet;
    baseVersion?: number;
  } | null>(null);
  const [versions, setVersions] = useState<number[] | null>(initialProduct ? [] : null);
  const [view, setView] = useState<Snapshot | null>(null);
  const base = "products/" + product;
  const resumable = draft && draft.baseVersion === view?.version ? draft : null;
  const compositionAction = view ? "Editar composição" : "Criar composição";
  const persist = async (editor: EditableSheet) => {
    if (draft?.saved === editor) return draft;
    const sheet = toSheet(editor);
    const next = await api<{ id: string; revision: number }>(
      base + "/drafts" + (draft ? "/" + draft.id : ""),
      draft ? "PUT" : "POST",
      draft ? { revision: draft.revision, sheet } : sheet,
    );
    setDraft({ ...next, saved: editor, baseVersion: view?.version });
    return next;
  };
  let pieceNumber = 0;
  let materialNumber = 0;
  return (
    <section>
      <h2>Ficha do produto e roteiro</h2>
      <p>Selecione um produto para consultar suas peças, materiais e etapas de fabricação.</p>
      <div className="sheet-toolbar">
      <label>
        Produto pai
        <select
          value={product}
          onChange={(e) => {
            const id = e.target.value;
            setProduct(id);
            setSheet(null);
            setDraft(null);
            setView(null);
            setVersions(null);
            if (id)
              void run(async () => {
                const path = "products/" + id + "/versions";
                const list = await api<number[]>(path);
                setVersions(list);
                if (list.length) setView(await api<Snapshot>(path + "/" + Math.max(...list)));
                else setSheet(firstSheet());
              });
          }}
        >
          <option value="">Selecione</option>
          {options(all.product)}
        </select>
      </label>
      {canEdit && <button onClick={() => onCatalog("product")}>Novo</button>}
      </div>
      {catalog}
      {product && (
        <>
          <div className="row">
            {versions?.map((v) => (
              <button
                key={v}
                aria-pressed={!sheet && view?.version === v}
                onClick={() =>
                  run(async () => {
                    setView(await api<Snapshot>(base + "/versions/" + v));
                    setSheet(null);
                  })
                }
              >
                Consultar V{v}
              </button>
            ))}
          </div>
          {view && !sheet && (
            <article key={view.version} className="published-sheet">
              <h3>
                {view.product.value.name} · V{view.version}
              </h3>
              {view.output && <p>Intermediário produzido · {view.output.materialCode} · {view.output.materialName} ({view.output.unitCode})</p>}
              <ul>
                {view.sheet.pieces.map((p, i) => (
                  <li key={p.partId}>
                    {view.parts[i].value.name} · {p.quantity} por kit ·{" "}
                    {p.steps.join(" → ")}
                  </li>
                ))}
                {view.sheet.materials.map((m, i) => (
                  <li key={i}>
                    {view.materials[i].material.value.name} · {m.quantity}{" "}
                    {view.materials[i].unit.value.code}
                  </li>
                ))}
              </ul>
              <LaserPlanner pieces={view.sheet.pieces.map((p,i) => ({...p, name:view.parts[i].value.name}))} />
            </article>
          )}
          {canEdit && !sheet && (view || versions?.length === 0) && (
            <button type="button" onClick={() => {
              setDraft(resumable);
              setSheet(resumable?.saved ?? (view ? editPublishedSheet(view.sheet) : firstSheet()));
            }}>
              {resumable ? "Retomar rascunho" : compositionAction}
            </button>
          )}
          {canEdit && sheet && (
            <form className="sheet-editor"
              onSubmit={(e) => {
                e.preventDefault();
                const publish =
                  (e.nativeEvent as SubmitEvent).submitter?.getAttribute(
                    "value",
                  ) === "publish";
                void run(async () => {
                  const next = await persist(sheet);
                  if (publish) {
                    await api(
                      base + "/drafts/" + next.id + "/publication",
                      "POST",
                      { revision: next.revision },
                    );
                    setDraft(null);
                    setSheet(null);
                    const list = await api<number[]>(base + "/versions");
                    setVersions(list);
                    setView(await api<Snapshot>(base + "/versions/" + Math.max(...list)));
                  }
                });
              }}
            >
              <h3>Composição do produto</h3>
              <label>Destino da produção<select value={sheet.output?.materialId ?? ""} onChange={e => {
                const item = all.material.find(m => m.id === e.target.value);
                setSheet({...sheet,output:item?.value.unitId ? {materialId:item.id,unitId:item.value.unitId} : null});
              }}>
                <option value="">Estoque de kits acabados</option>
                {all.material.filter(m=>m.value.active && all.unit.some(u=>u.id===m.value.unitId && u.value.active)).map(m=>
                  <option key={m.id} value={m.id}>{m.value.code} · {m.value.name} ({all.unit.find(u=>u.id===m.value.unitId)!.value.code})</option>)}
              </select></label>
              {sheet.lines.map(({ key, item }) => {
                const isPiece = "partId" in item;
                const replaceItem = (next: Piece | Material) => setSheet({
                  ...sheet, lines: sheet.lines.map(line => line.key === key ? { key, item: next } : line),
                });
                return <fieldset key={key}>
                  <legend>{isPiece ? "Peça " + ++pieceNumber : "Material " + ++materialNumber}</legend>
                  <label>Tipo de item<select value={isPiece ? "part" : "material"}
                    ref={select => {
                      if (select && focusLine.current === key) {
                        focusLine.current = null;
                        select.focus();
                      }
                    }}
                    onChange={e => replaceItem(e.target.value === "part" ? blankPiece() :
                      { materialId: "", quantity: 1, unitId: "" })}>
                    <option value="part">Peça</option><option value="material">Matéria-prima</option>
                  </select></label>
                  <ItemSearch
                    key={isPiece ? "part:" + item.partId : "material:" + item.materialId}
                    label={isPiece ? "Peça do kit" : "Matéria-prima do produto"}
                    items={isPiece ? all.part : all.material}
                    id={isPiece ? item.partId : item.materialId}
                    choose={id => replaceItem(isPiece ? { ...item, partId: id } : {
                      ...item, materialId: id, unitId: all.material.find(m => m.id === id)?.value.unitId || "",
                    })}
                    create={() => onCatalog(isPiece ? "part" : "material")}
                  />
                  <label>
                    {isPiece ? "Quantidade por kit" : "Quantidade por produto"}
                    <input
                      type="number"
                      min={isPiece ? 1 : 0.000001}
                      step={isPiece ? 1 : 0.000001}
                      required
                      value={item.quantity}
                      onChange={(e) =>
                        replaceItem({ ...item, quantity: Number(e.target.value) })
                      }
                    />
                  </label>
                  {isPiece
                    ? <PieceRouteFields piece={item} update={replaceItem} />
                    : <span>{all.unit.find(u => u.id === item.unitId)?.value.code}</span>}
                  <button type="button" onClick={() => setSheet({
                    ...sheet, lines: sheet.lines.filter(line => line.key !== key),
                  })}>
                    {isPiece ? "Remover peça" : "Remover material"}
                  </button>
                </fieldset>;
              })}
              <button className="add-line" type="button" onClick={() => {
                const key = (sheet.lines.at(-1)?.key ?? 0) + 1;
                focusLine.current = key;
                setSheet({ ...sheet, lines: [...sheet.lines, { key, item: blankPiece() }] });
              }}>
                <span aria-hidden="true">+ </span>Adicionar item
              </button>
              <div className="row">
                <button type="submit" value="save">Salvar rascunho</button>
                {canPublish && <button type="submit" value="publish">Publicar ficha</button>}
                <button type="button" onClick={() => setSheet(null)}>Cancelar edição</button>
              </div>
            </form>
          )}
        </>
      )}
    </section>
  );
}
function PieceRouteFields({ piece, update }: { piece: Piece; update: (piece: Piece) => void }) {
  return <>
    <RouteEditor steps={piece.steps} update={steps => {
      const retained = Object.entries(piece.stageMinutes ?? {}).filter(([name]) => steps.includes(name));
      update({ ...piece, steps, stageMinutes: Object.fromEntries(retained) });
    }} />
    {[...new Set(piece.steps)].map(step => {
      const derived = routeMinutes(piece, step);
      return <label key={step}>Minutos por kit em {step}
        <input type="number" min="0" step="any" value={derived ?? piece.stageMinutes?.[step] ?? ""}
          readOnly={derived !== undefined} placeholder="0"
          onChange={e => update({ ...piece, stageMinutes: { ...piece.stageMinutes, [step]: Number(e.target.value) } })} />
      </label>;
    })}
    <details>
      <summary>Parâmetros de corte</summary>
      {([
        ["thicknessMm", "Espessura (mm)"],
        ["piecesPerPlate", "Peças por placa"],
        ["minutesPerCut", "Minutos por corte"],
      ] as const).map(([key, label]) => <label key={key}>
        {label}
        <input type="number" min="0" step={key === "piecesPerPlate" ? 1 : "any"} value={piece[key] ?? ""}
          onChange={e => update({
            ...piece,
            ...(key === "piecesPerPlate" ? { piecesPerCut: undefined } : {}),
            [key]: e.target.value ? Number(e.target.value) : undefined,
          })} />
      </label>)}
      <p>Peças por corte (duas placas): {piece.piecesPerPlate ? piece.piecesPerPlate * 2 : piece.piecesPerCut ?? "—"}. O tempo do corte é calculado pelo rendimento.</p>
    </details>
  </>;
}
function ItemSearch({label,items,id,choose,create}:{
  label:string; items:Item[]; id:string; choose:(id:string)=>void; create:()=>void;
}){
  const format=(item:Item)=>item.value.code+" · "+item.value.name;
  const selected=items.find(item=>item.id===id);
  const [query,setQuery]=useState(selected ? format(selected) : "");
  const [open,setOpen]=useState(false);
  const input=useRef<HTMLInputElement>(null);
  const hits=items.filter(item=>item.value.active && format(item).toLocaleLowerCase().includes(query.trim().toLocaleLowerCase())).slice(0,12);
  return <div className="item-search" onBlur={event=>{if(!event.currentTarget.contains(event.relatedTarget))setOpen(false)}}>
    <label>{label}<span><input ref={input} required placeholder="Digite o código ou o nome" value={query}
      onFocus={event=>event.target.select()} onChange={event=>{
        const text=event.target.value;
        setQuery(text);setOpen(true);
        event.target.setCustomValidity(selected && text===format(selected) ? "" : "Selecione um item da lista.");
      }}/><span aria-hidden="true" className="search-icon" /></span></label>
    {open && <div className="search-results">{hits.map(item=><button type="button" key={item.id} onClick={()=>{
      input.current!.setCustomValidity("");setQuery(format(item));choose(item.id);setOpen(false);
    }}>{format(item)}</button>)}{!hits.length && <span>Nenhum item encontrado</span>}</div>}
    <button type="button" className="text-action" onClick={create}>Cadastrar {label==="Peça do kit"?"peça":"matéria-prima"}</button>
  </div>;
}
const standardSteps=["corte","lixamento","pintura","montagem"];
function RouteEditor({steps,update}:{steps:string[];update:(steps:string[])=>void}){
  const [choices]=useState(()=>Array.from(new Set([...standardSteps,...steps])));
  const dragged=useRef<number | null>(null);
  function move(from:number,to:number){
    if(to<0 || to>=steps.length || from===to)return;
    const next=[...steps];next.splice(to,0,next.splice(from,1)[0]);update(next);
  }
  return <div className="route-editor"><strong>Etapas da peça</strong>
    <div className="route-choices">{choices.map((step,rank)=><label key={step}><input type="checkbox" checked={steps.includes(step)}
      onChange={event=>{
        if(!event.target.checked){update(steps.filter(s=>s!==step));return}
        const index=steps.findIndex(s=>choices.indexOf(s)>rank);
        const next=[...steps];next.splice(index<0?next.length:index,0,step);update(next);
      }}/>{step}</label>)}</div>
    <strong>Prévia do roteiro</strong><p>Arraste as etapas para alterar a ordem.</p>
    <ul className="route-preview" aria-label="Prévia do roteiro">{steps.map((step,i)=><li key={step}>
      <button type="button" aria-label={step} draggable onDragStart={event=>{dragged.current=i;event.dataTransfer.setData("text/plain",step)}}
        onDragOver={event=>event.preventDefault()} onDrop={event => {
          event.preventDefault();
          if (dragged.current !== null) {
            move(dragged.current, i);
          }
          dragged.current = null;
        }}
        onDragEnd={()=>{dragged.current=null}}
        onKeyDown={event=>{if(["ArrowLeft","ArrowRight"].includes(event.key)){event.preventDefault();move(i,i+(event.key==="ArrowLeft"?-1:1))}}}
        title="Arraste ou use as setas do teclado">{step}</button></li>)}</ul>
  </div>;
}
