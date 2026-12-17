/**
 * The operation ids this panel calls, exactly as `manifest.json` (and the contract, section 3) declares them.
 * The bridge client and the dev mock host name operations only through these constants.
 */
export const OPERATIONS = {
  rulesList: "rules.list",
  rulesSet: "rules.set",
  rulesRemove: "rules.remove",
  interceptsObserve: "intercepts.observe",
  interceptsResume: "intercepts.resume",
} as const;

export type OperationId = (typeof OPERATIONS)[keyof typeof OPERATIONS];

export const OPERATION_KINDS: Record<OperationId, "once" | "stream"> = {
  "rules.list": "once",
  "rules.set": "once",
  "rules.remove": "once",
  "intercepts.observe": "stream",
  "intercepts.resume": "once",
};
