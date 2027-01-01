import { handle } from "./media.mjs";
Deno.serve(req => handle(req, name => Deno.env.get(name), fetch));
