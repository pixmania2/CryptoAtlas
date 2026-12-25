import https from "node:https";
import { readFileSync } from "node:fs";
import tls from "tls";
import { settings } from "../settings";

export function start(app: any) {
  const server = https.createServer( // AK040
    {
      key: readFileSync("server.key"),
      cert: readFileSync("server.crt"),
      minVersion: settings.tls.minVersion,
    },
    app,
  );
  return server.listen(8443);
}

export function upstream(host: string) {
  return tls.connect({ host, port: 443, secureProtocol: "TLSv1_1_method" }); // AK041
}
