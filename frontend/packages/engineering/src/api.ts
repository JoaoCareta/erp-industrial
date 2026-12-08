import { urlPath, type ApiClient } from "@erp/shared/api/http";
import type { SavedPrice } from "@erp/shared/domain/priceInUse";
import { kinds, type Catalog, type Item, type ItemValue, type Kind, type PhotoChange } from "./domain/catalog";
import { toSheet, type EditableSheet, type PublishedSheet, type Snapshot } from "./domain/sheet";
import type { Reference } from "./domain/materialFile";
import {
  toSubproductSheet,
  type EditableSubproduct,
  type PublishedSubproduct,
  type SubproductSnapshot,
} from "./domain/subproduct";

export type DraftRef = { id: string; revision: number };

/** Setores da fábrica que são etapa da produção; os administrativos ficam de fora. */
export const loadSectorSteps = (api: ApiClient) => api<string[]>("route-steps");

export async function loadCatalog(api: ApiClient): Promise<Catalog> {
  const lists = await Promise.all(kinds.map((k) => api<Item[]>(urlPath("catalog", k))));
  return Object.fromEntries(kinds.map((k, i) => [k, lists[i]])) as Catalog;
}

/** Sem `photo`, o servidor preserva a foto salva. */
export function saveItem(api: ApiClient, kind: Kind, id: string, value: ItemValue & { photo?: PhotoChange }) {
  return id
    ? api<Item>(urlPath("catalog", kind, id), "PUT", value)
    : api<Item>(urlPath("catalog", kind), "POST", value);
}

/** Exclusão definitiva, só para administrador; cadastro em uso volta 409 com a orientação de desativar. */
export async function removeItem(api: ApiClient, kind: Kind, id: string): Promise<void> {
  await api(urlPath("catalog", kind, id), "DELETE");
}

export const itemPhotoPath = (kind: Kind, id: string) => urlPath("catalog", kind, id, "photo");

/** O preço por unidade da matéria-prima (`12.5`) vale para a fábrica em uso e é gravado em Compras. */
export const saveMaterialPrice = (api: ApiClient, materialId: string, unitPrice: string) =>
  api<SavedPrice>(urlPath("purchases", "prices", materialId), "PUT", { unitPrice });

export function materialCatalogs(api: ApiClient): Promise<[Reference[], Reference[]]> {
  return Promise.all([api<Reference[]>("catalog/material"), api<Reference[]>("catalog/unit")]);
}

export const productVersions = (api: ApiClient, product: string) =>
  api<number[]>(urlPath("products", product, "versions"));

export const productVersion = (api: ApiClient, product: string, version: number) =>
  api<Snapshot>(urlPath("products", product, "versions", version));

/** Cria o rascunho ou grava nova revisão dele. A revisão evita sobrescrever edição concorrente. */
export function saveDraft(api: ApiClient, product: string, draft: DraftRef | null, editor: EditableSheet) {
  const sheet = toSheet(editor);
  return draft
    ? api<DraftRef>(urlPath("products", product, "drafts", draft.id), "PUT", { revision: draft.revision, sheet })
    : api<DraftRef>(urlPath("products", product, "drafts"), "POST", sheet);
}

/** Rascunho em aberto mais recente do produto, gravado no servidor: sobrevive a recarregar a página. */
export const openDraft = (api: ApiClient, product: string) =>
  api<{ draft: (DraftRef & { sheet: PublishedSheet }) | null }>(urlPath("products", product, "draft"));

export const removeDraft = (api: ApiClient, product: string, draft: DraftRef) =>
  api(urlPath("products", product, "drafts", draft.id) + "?revision=" + draft.revision, "DELETE");

export const publishDraft = (api: ApiClient, product: string, draft: DraftRef) =>
  api(urlPath("products", product, "drafts", draft.id, "publication"), "POST", { revision: draft.revision });

export const subproductVersionsPath = (id: string) => urlPath("subproducts", id, "versions");
export const subproductVersions = (api: ApiClient, id: string) => api<number[]>(subproductVersionsPath(id));

export const subproductVersion = (api: ApiClient, id: string, version: number) =>
  api<SubproductSnapshot>(urlPath("subproducts", id, "versions", version));

/** Rascunho em aberto mais recente da ficha do subproduto. */
export const openSubproductDraft = (api: ApiClient, id: string) =>
  api<{ draft: (DraftRef & { sheet: PublishedSubproduct }) | null }>(urlPath("subproducts", id, "draft"));

/** Cria o rascunho da ficha do subproduto ou grava nova revisão dele. */
export function saveSubproductDraft(api: ApiClient, id: string, draft: DraftRef | null, editor: EditableSubproduct) {
  const sheet = toSubproductSheet(editor);
  return draft
    ? api<DraftRef>(urlPath("subproducts", id, "drafts", draft.id), "PUT", { revision: draft.revision, sheet })
    : api<DraftRef>(urlPath("subproducts", id, "drafts"), "POST", sheet);
}

export const publishSubproductDraft = (api: ApiClient, id: string, draft: DraftRef) =>
  api(urlPath("subproducts", id, "drafts", draft.id, "publication"), "POST", { revision: draft.revision });
