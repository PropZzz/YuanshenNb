import { screen } from "@testing-library/react";
import type { UserEvent } from "@testing-library/user-event";

/** Query the document because options are portalled outside their labelled form. */
export async function selectOption(user: UserEvent, trigger: HTMLElement, value: string) {
  await user.click(trigger);
  const option = screen.getAllByRole("option").find(option => option.dataset.value === value);
  if (!option) throw new Error(`No option for ${value}`);
  await user.click(option);
}
