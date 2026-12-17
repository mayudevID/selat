import { handler } from "../_shared/payment.ts";
Deno.serve(handler("midtrans-webhook"));
