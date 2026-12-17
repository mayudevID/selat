import { handler } from "../_shared/payment.ts";
Deno.serve(handler("payment-reconcile"));
