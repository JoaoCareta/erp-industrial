/** Dígitos do número da OS na tela. */
const ORDER_DIGITS = 4;

/** `OS-0007`: o número sequencial da OS na unidade, nunca o identificador interno. */
export const orderNumber = (number: number) => "OS-" + String(number).padStart(ORDER_DIGITS, "0");
