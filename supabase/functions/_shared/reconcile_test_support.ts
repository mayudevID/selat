// Test-only signature helper; fixture secret is not a real credential.
export const reconcileFixtureSecret = "a".repeat(64);
export async function reconcileRequest(nonce = crypto.randomUUID(), offsetSeconds = 0, body: unknown = {},
    secret = reconcileFixtureSecret): Promise<Request> {
  const time = String(Math.floor(Date.now()/1000)+offsetSeconds);
  const bytes = Uint8Array.from(secret.match(/../g)!, v=>parseInt(v,16));
  const key = await crypto.subtle.importKey("raw",bytes,{name:"HMAC",hash:"SHA-256"},false,["sign"]);
  const digest = await crypto.subtle.sign("HMAC",key,new TextEncoder().encode("selat-reconcile-v1:"+time+":"+nonce));
  const signature = Array.from(new Uint8Array(digest), b=>b.toString(16).padStart(2,"0")).join("");
  return new Request("http://localhost/test", {method:"POST",headers:{
    "Content-Type":"application/json","X-Selat-Time":time,"X-Selat-Nonce":nonce,"X-Selat-Signature":signature
  },body:JSON.stringify(body)});
}
