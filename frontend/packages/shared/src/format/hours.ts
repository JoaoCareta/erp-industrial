const HOUR_MINUTES = 60;
const MINUTE_DIGITS = 2;

/** Minutos como a fábrica fala: `42 h 30`, `39 h`, `45 min`. */
export function displayHours(minutes: number): string {
  const whole = Math.round(minutes);
  const hours = Math.floor(whole / HOUR_MINUTES);
  const rest = whole % HOUR_MINUTES;
  if (!hours && rest) return `${rest} min`;
  return hours.toLocaleString("pt-BR") + " h" + (rest ? " " + String(rest).padStart(MINUTE_DIGITS, "0") : "");
}

/** O tempo trabalhado na tela: o `displayHours`, menos o "0 h" do zero, que aqui é "0 min". */
export const workedTime = (minutes: number) => (minutes === 0 ? "0 min" : displayHours(minutes));
