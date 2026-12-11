import { handlePhoto } from "./photo.mjs";
Deno.serve((request) => handlePhoto(request, (name) => Deno.env.get(name), fetch));
