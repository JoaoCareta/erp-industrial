import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { expect } from "vitest";

/** Na Engenharia, busca [item] ("KIT · Kit") no campo [label] da escolha da ficha e abre a ficha dele. */
export async function pickSheet(label: string, item: string) {
  const search = await screen.findByRole("combobox", { name: label });
  // Enquanto o catálogo carrega, a tela inteira fica desabilitada.
  await waitFor(() => expect(search.matches(":disabled")).toBe(false));
  fireEvent.change(screen.getByRole("combobox", { name: label }), { target: { value: item } });
  await act(() => Promise.resolve(fireEvent.click(screen.getByRole("button", { name: item }))));
}
