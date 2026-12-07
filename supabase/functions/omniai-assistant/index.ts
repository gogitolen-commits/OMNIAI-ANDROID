import { handleAssistant } from "./assistant.ts";

Deno.serve((request) => handleAssistant(request, (name) => Deno.env.get(name), fetch));
