import { fireEvent, screen, waitFor } from "@testing-library/react";
import { expect } from "vitest";
import { settled } from "./settled";

/** Preenche o campo [label]. Numa lista, espera antes a opção chegar do servidor: a escolha feita com a lista vazia se perde. */
export async function field(label: string, value: string) {
  const input = await screen.findByLabelText(label, { exact: true });
  if (input instanceof HTMLSelectElement)
    await waitFor(() => expect([...input.options].map((option) => option.value)).toContain(value));
  fireEvent.change(input, { target: { value } });
  await settled();
}
