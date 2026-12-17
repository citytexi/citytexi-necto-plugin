// Panel text. English source strings are the keys; Korean comes from `ko.ts`. Values the app sent
// (reasons, error messages, headers) are shown as they are and never pass through here.
import { createTranslator } from "@necto/bridge";
import type { ErrorCode } from "../model/validate.ts";
import { KO } from "./ko.ts";

export const t = createTranslator({ ko: KO });

export function errorText(code: ErrorCode): string {
  switch (code) {
    case "required":
      return t("Required.");
    case "headerName":
      return t("Use letters, digits and !#$%&'*+-.^_`|~ only.");
    case "headerValue":
      return t("Use printable ASCII and tabs only. No line breaks.");
    case "method":
      return t("Use an uppercase token such as GET, 1 to 32 characters.");
    case "status":
      return t("Use a status code from 100 to 999.");
    case "remaining":
      return t("Use a whole number of 1 or more, or leave it empty for no limit.");
    case "glob":
      return t("A glob cannot end with a single backslash.");
    case "jsonPointer":
      return t("Use a JSON Pointer: empty, or starting with /.");
    case "patch":
      return t("Each item needs op (add, remove, replace, move, copy or test) and the fields that op uses.");
    case "patchJson":
      return t("Enter a JSON array of patch operations.");
    case "base64":
      return t("This is not valid base64.");
    case "bodyTooLarge":
      return t("The body is larger than 524288 bytes.");
    case "url":
      return t("Use an absolute http or https URL.");
    case "idLength":
      return t("The id must be 1 to 128 characters.");
    case "nameLength":
      return t("The name can be at most 200 characters.");
    case "operationsEmpty":
      return t("Add at least one operation.");
    case "setStatusTarget":
      return t("Set status works only on responses.");
    case "inputTooLarge":
      return t("This is larger than 57344 bytes, so it cannot be sent. Make the body smaller.");
    case "notConnected":
      return t("Not connected to the app. Try again after it reconnects.");
    case "alreadyRemoved":
      return t("This rule was already deleted.");
  }
}
