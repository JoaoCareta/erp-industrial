/** O tempo de cada movimento, em ms: o do uso diário fica abaixo de 300; o valor que mudou fica aceso por mais tempo. */
const TRAVEL_MS = 280;
const GROW_MS = 200;
const GLOW_MS = 1100;
/** Quem chega depois disso (a tela demorou a carregar) aparece no lugar, sem viagem. */
const DEPARTURE_LIMIT_MS = 1500;
const HALF = 2;
const ENTER = "cubic-bezier(0.2, 0.8, 0.2, 1)";

/** O aparelho aceita movimento: com "reduzir movimento" ligado, nada viaja, desliza nem cresce. */
export const moves = () =>
  typeof window.matchMedia === "function" && window.matchMedia("(prefers-reduced-motion: no-preference)").matches;

/** A animação roda por cima do estado que já vale: o navegador sem ela mostra o elemento no lugar. */
function play(element: Element, frames: Keyframe[], duration: number, easing = ENTER): Animation | null {
  return typeof element.animate === "function" ? element.animate(frames, { duration, easing }) : null;
}

/** A linha que acabou de entrar (amarelo) ou de ser estornada (vermelho) acende e apaga; vale também sem movimento. */
export const glow = (element: Element, color: string) =>
  play(element, [{ backgroundColor: color }, { backgroundColor: "transparent" }], GLOW_MS, "ease-out");

/** O elemento desliza de [offset] px acima (negativo) ou abaixo até o lugar dele. */
export const slide = (element: Element, offset: number) =>
  play(element, [{ transform: `translateY(${offset}px)` }, { transform: "none" }], TRAVEL_MS);

/** Abre a janela, que cresce a partir do botão clicado; aberta sozinha, do próprio centro. */
export function openDialog(dialog: HTMLDialogElement | null) {
  // O modo estrito roda o efeito duas vezes; abrir uma janela já aberta é erro.
  if (!dialog || dialog.open) return;
  const opener = document.activeElement;
  dialog.showModal();
  if (!moves()) return;
  const box = dialog.getBoundingClientRect();
  const from = opener && opener !== document.body ? opener.getBoundingClientRect() : box;
  const transformOrigin =
    `${from.left + from.width / HALF - box.left}px ` + `${from.top + from.height / HALF - box.top}px`;
  play(
    dialog,
    [
      { opacity: 0, transform: "scale(0.86)", transformOrigin },
      { opacity: 1, transform: "none", transformOrigin },
    ],
    GROW_MS,
  );
}

/** A caixa do texto, sem o respiro do botão em volta dele: a viagem vai de texto a texto. */
function textBox(element: Element): DOMRect {
  const range = document.createRange();
  range.selectNodeContents(element);
  return range.getBoundingClientRect();
}

let departure: { id: string; box: DOMRect; at: number } | null = null;

/** O texto clicado na lista (o número da OS) diz de onde sai; [arrive], na tela seguinte, o traz de lá. */
export function depart(id: string, element: Element | null) {
  departure = element && moves() ? { id, box: textBox(element), at: performance.now() } : null;
}

/** O mesmo texto na tela nova cresce do lugar de onde saiu até o dele. Serve de `ref`: só a primeira chegada anima. */
export function arrive(id: string, element: Element | null) {
  if (!element || departure?.id !== id) return;
  const { box, at } = departure;
  departure = null;
  const to = textBox(element);
  if (performance.now() - at > DEPARTURE_LIMIT_MS || !to.height) return;
  const transform = `translate(${box.left - to.left}px, ${box.top - to.top}px) scale(${box.height / to.height})`;
  play(
    element,
    [
      { transform, transformOrigin: "0 0" },
      { transform: "none", transformOrigin: "0 0" },
    ],
    TRAVEL_MS,
  );
}

/**
 * Uma cópia de [card] viaja da caixa [from] até o lugar dele, por cima da página (as colunas do quadro cortam o que passa
 * delas). A cópia fica fora da leitura e do foco; o cartão de verdade já está no lugar e aparece quando ela chega.
 */
export function travel(card: HTMLElement, from: DOMRect) {
  if (!moves() || typeof card.animate !== "function") return;
  const to = card.getBoundingClientRect();
  // No celular só uma etapa aparece: sem a raia de origem ou a de destino à vista, não há viagem.
  if (!to.width || !from.width) return;
  const copy = card.cloneNode(true) as HTMLElement;
  copy.setAttribute("aria-hidden", "true");
  copy.inert = true;
  copy.classList.add("travelling");
  Object.assign(copy.style, { left: `${to.left}px`, top: `${to.top}px`, width: `${to.width}px` });
  document.body.append(copy);
  const transform = `translate(${from.left - to.left}px, ${from.top - to.top}px)`;
  card.animate([{ opacity: 0 }, { opacity: 0 }], { duration: TRAVEL_MS });
  const flight = play(copy, [{ transform }, { transform: "none" }], TRAVEL_MS);
  const land = () => copy.remove();
  flight?.finished.then(land, land);
}
