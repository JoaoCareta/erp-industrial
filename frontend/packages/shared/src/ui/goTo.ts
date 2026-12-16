/** Leva a pessoa até [heading]: o foco vai a ele e a tela rola até ele ficar no alto, mesmo se já aparecia no pé. */
export function goTo(heading: HTMLElement | null) {
  heading?.focus({ preventScroll: true });
  heading?.scrollIntoView({ block: "start" });
}
