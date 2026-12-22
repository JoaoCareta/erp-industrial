import type { Order, OrderStatus } from "./order";

/** A aba e a busca da lista de ordens. */
export type ListView = { status: OrderStatus; search: string };

const start: ListView = { status: "released", search: "" };
let kept = start;

/** A lista guarda a aba e a busca enquanto a pessoa abre uma OS; recarregar a página começa de novo. */
export function keepListView(view: ListView) {
  kept = view;
}

/** A OS aberta ([order]) leva a lista à aba dela: a recém-criada volta em Rascunhos, e a encerrada em Encerradas. */
export function followOrder({ status }: Pick<Order, "status">) {
  if (kept.status !== status) kept = { status, search: "" };
}

/** A lista com que a tela abre: a guardada ao voltar de uma OS ([returning]); senão, as abertas. */
export const openingListView = (returning: boolean): ListView => (returning ? kept : start);
