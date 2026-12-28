import { act } from "@testing-library/react";
import { vi } from "vitest";

/**
 * Espera as leituras que o último passo disparou e a tela que ainda está sendo baixada. Sem isto, elas chegam depois do teste, fora
 * do `act`, e a tela muda sem ninguém conferir.
 */
export const settled = () => act(() => vi.dynamicImportSettled());
