"use strict";

/**
 * Self-signed TLS material for the bridge, without any external dependency.
 *
 * The bridge must be able to create its own certificate on a machine that has
 * nothing installed (no OpenSSL, no admin rights, no certificate store access),
 * so the X.509 structure is built here directly. Node can only parse
 * certificates, not create them, and shelling out to OpenSSL or PowerShell would
 * make the product depend on tooling that a clean Windows install does not have.
 *
 * The certificate is a normal self-signed leaf with Subject Alternative Names
 * for localhost, the machine name and every LAN address the bridge advertises.
 * Clients pin its SHA-256 fingerprint (delivered in the QR pairing payload), so
 * the self-signature is not what provides security — the pin is. The file is
 * verified with Node's own X509Certificate parser after it is written; if that
 * verification fails the bridge keeps serving plain HTTP rather than a broken
 * TLS endpoint.
 */

const crypto = require("node:crypto");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");

// ---------------------------------------------------------------------------
// Minimal DER encoder
// ---------------------------------------------------------------------------

function derLength(length) {
  if (length < 0x80) return Buffer.from([length]);
  const bytes = [];
  let value = length;
  while (value > 0) {
    bytes.unshift(value & 0xff);
    value >>= 8;
  }
  return Buffer.from([0x80 | bytes.length, ...bytes]);
}

function tlv(tag, content) {
  const body = Buffer.isBuffer(content) ? content : Buffer.from(content);
  return Buffer.concat([Buffer.from([tag]), derLength(body.length), body]);
}

const sequence = (...items) => tlv(0x30, Buffer.concat(items.map((item) => (Buffer.isBuffer(item) ? item : Buffer.from(item)))));
const set = (...items) => tlv(0x31, Buffer.concat(items));
const octetString = (value) => tlv(0x04, Buffer.from(value));
const utf8 = (value) => tlv(0x0c, Buffer.from(String(value), "utf8"));
const boolean = (value) => tlv(0x01, Buffer.from([value ? 0xff : 0x00]));
const nullValue = () => Buffer.from([0x05, 0x00]);

function integer(value) {
  let bytes = Buffer.isBuffer(value) ? Buffer.from(value) : Buffer.from([value]);
  let start = 0;
  while (start < bytes.length - 1 && bytes[start] === 0x00 && (bytes[start + 1] & 0x80) === 0) start += 1;
  bytes = bytes.subarray(start);
  if (bytes[0] & 0x80) bytes = Buffer.concat([Buffer.from([0x00]), bytes]);
  return tlv(0x02, bytes);
}

function oid(dotted) {
  const parts = String(dotted).split(".").map(Number);
  const bytes = [40 * parts[0] + parts[1]];
  for (const part of parts.slice(2)) {
    const chunk = [];
    let value = part;
    do {
      chunk.unshift(value & 0x7f);
      value >>= 7;
    } while (value > 0);
    for (let i = 0; i < chunk.length - 1; i += 1) chunk[i] |= 0x80;
    bytes.push(...chunk);
  }
  return tlv(0x06, Buffer.from(bytes));
}

function bitString(buffer) {
  return tlv(0x03, Buffer.concat([Buffer.from([0x00]), buffer]));
}

/** UTCTime for years 1950-2049, GeneralizedTime outside that range. */
function timeValue(date) {
  const iso = date.toISOString();
  if (date.getUTCFullYear() >= 1950 && date.getUTCFullYear() < 2050) {
    return tlv(0x17, Buffer.from(iso.slice(2, 19).replace(/[-:T]/g, "") + "Z", "ascii"));
  }
  return tlv(0x18, Buffer.from(iso.slice(0, 19).replace(/[-:T]/g, "") + "Z", "ascii"));
}

function rdn(commonName, organization) {
  const attrs = [];
  if (organization) attrs.push(set(sequence(oid("2.5.4.10"), utf8(organization))));
  attrs.push(set(sequence(oid("2.5.4.3"), utf8(commonName))));
  return sequence(...attrs);
}

/** subjectAltName: DNS names as [2] IA5String, addresses as [7] OCTET STRING. */
function subjectAltName({ dns = [], ips = [] }) {
  const names = [];
  for (const name of dns) names.push(tlv(0x82, Buffer.from(name, "ascii")));
  for (const address of ips) {
    const family = address.includes(":") ? 6 : 4;
    const raw = address.includes(":") ? ipv6Bytes(address) : address.split(".").map(Number);
    if (family === 4 && raw.length !== 4) continue;
    names.push(tlv(0x87, Buffer.from(raw)));
  }
  return sequence(...names);
}

function ipv6Bytes(address) {
  const expanded = address.replace(/^\[|\]$/g, "");
  const [head, tail] = expanded.split("::");
  const left = head ? head.split(":") : [];
  const right = tail ? tail.split(":") : [];
  const missing = 8 - left.length - right.length;
  const groups = [...left, ...Array(Math.max(0, missing)).fill("0"), ...right];
  const bytes = [];
  for (const group of groups) {
    const value = parseInt(group || "0", 16);
    bytes.push((value >> 8) & 0xff, value & 0xff);
  }
  return bytes.slice(0, 16);
}

function extension(derOid, critical, value) {
  return sequence(oid(derOid), ...(critical ? [boolean(true)] : []), octetString(value));
}

// ---------------------------------------------------------------------------

const SHA256_RSA = "1.2.840.113549.1.1.11";

/**
 * Build a self-signed certificate for the given names.
 * Returns { cert, key, fingerprint, serial } with PEM text.
 */
function createSelfSigned({ commonName, dns = [], ips = [], days = 3650 }) {
  const { privateKey, publicKey } = crypto.generateKeyPairSync("rsa", { modulusLength: 2048 });
  const serial = crypto.randomBytes(16);
  serial[0] &= 0x7f; // stay positive
  const now = new Date();
  const notBefore = new Date(now.getTime() - 60 * 60 * 1000);
  const notAfter = new Date(now.getTime() + days * 24 * 60 * 60 * 1000);
  const algorithm = sequence(oid(SHA256_RSA), nullValue());
  const name = rdn(commonName, "OMP Bridge");
  const publicKeyInfo = publicKey.export({ type: "spki", format: "der" });

  const extensions = sequence(
    extension("2.5.29.19", true, sequence(boolean(true))), // basicConstraints CA:TRUE
    extension("2.5.29.15", true, bitString(Buffer.from([0x80 | 0x20]))), // keyUsage digitalSignature|keyEncipherment
    extension("2.5.29.14", false, octetString(crypto.createHash("sha1").update(publicKeyInfo).digest())), // subjectKeyIdentifier
    extension("2.5.29.17", false, subjectAltName({ dns, ips })),
  );

  const tbs = sequence(
    tlv(0xa0, integer(2)), // version v3
    integer(serial),
    algorithm,
    name, // issuer
    sequence(timeValue(notBefore), timeValue(notAfter)),
    name, // subject
    publicKeyInfo,
    tlv(0xa3, extensions), // extensions [3] EXPLICIT
  );

  const signature = crypto.sign("sha256", tbs, privateKey);
  const certDer = sequence(tbs, algorithm, bitString(signature));
  const cert = toPem(certDer, "CERTIFICATE");
  const key = privateKey.export({ type: "pkcs8", format: "pem" });
  return { cert, key, fingerprint: fingerprintOfDer(certDer), serial: serial.toString("hex") };
}

function toPem(der, label) {
  const base64 = der.toString("base64").replace(/(.{64})/g, "$1\n").trim();
  return `-----BEGIN ${label}-----\n${base64}\n-----END ${label}-----\n`;
}

function formatFingerprint(digest) {
  return digest.toUpperCase().replace(/(.{2})(?!$)/g, "$1:");
}

function fingerprintOfDer(der) {
  return formatFingerprint(crypto.createHash("sha256").update(der).digest("hex"));
}

/** Colon separated, uppercase, SHA-256 of the DER encoding. */
function fingerprintOf(certificate) {
  if (typeof certificate === "string") return fingerprintOfDer(new crypto.X509Certificate(certificate).raw);
  if (certificate && certificate.raw) return fingerprintOfDer(certificate.raw);
  throw new TypeError("fingerprintOf krever en PEM-streng eller et X509Certificate.");
}

/** Hex without separators, for pins where a compact value is easier. */
function compactFingerprint(fingerprint) {
  return String(fingerprint || "").replace(/[^0-9a-f]/gi, "").toLowerCase();
}

function certificateNames(entry) {
  const names = String(entry.subjectAltName || "")
    .split(",")
    .map((part) => part.trim());
  const dns = names.filter((part) => part.startsWith("DNS:")).map((part) => part.slice(4));
  const ips = names.filter((part) => part.startsWith("IP Address:")).map((part) => part.slice(11));
  return { dns, ips };
}

function addressBytes(value) {
  const text = String(value || "").trim();
  if (!text) return null;
  if (text.includes(":")) return ipv6Bytes(text);
  const parts = text.split(".").map(Number);
  return parts.length === 4 && parts.every((part) => Number.isInteger(part) && part >= 0 && part <= 255) ? parts : null;
}

function sameAddress(a, b) {
  const left = addressBytes(a);
  const right = addressBytes(b);
  if (!left || !right) return String(a) === String(b);
  return left.length === right.length && left.every((byte, index) => byte === right[index]);
}

/**
 * Names the certificate must always cover.
 *
 * Deliberately no LAN addresses: the certificate is pinned by fingerprint, and a
 * DHCP lease change must not rotate the certificate — that would lock out every
 * paired phone until it was paired again. Clients verify the pin, not the host
 * name, so the address does not have to appear in the SAN.
 */
function neededNames(commonName) {
  const dns = new Set(["localhost", commonName, `${commonName}.local`]);
  const ips = new Set(["127.0.0.1", "::1"]);
  return { dns: [...dns], ips: [...ips] };
}

/**
 * Read or create the certificate under `directory`. Reuses a valid certificate
 * as long as it covers the stable names above and is valid for another week.
 */
function ensureCertificate(directory, { commonName, days = 3650, log = () => {} } = {}) {
  const name = commonName || os.hostname() || "omp-bridge";
  const needed = neededNames(name);
  const keyFile = path.join(directory, "key.pem");
  const certFile = path.join(directory, "cert.pem");
  const reuse = () => {
    try {
      const cert = fs.readFileSync(certFile, "utf8");
      const key = fs.readFileSync(keyFile, "utf8");
      const parsed = new crypto.X509Certificate(cert);
      const validTo = Date.parse(parsed.validTo);
      if (!Number.isFinite(validTo) || validTo - Date.now() < 7 * 24 * 60 * 60 * 1000) return null;
      const covered = certificateNames(parsed);
      const missingDns = needed.dns.filter((entry) => !covered.dns.includes(entry));
      const missingIps = needed.ips.filter((entry) => !covered.ips.some((seen) => sameAddress(seen, entry)));
      if (missingDns.length || missingIps.length) {
        log("info", `TLS-sertifikatet mangler ${[...missingDns, ...missingIps].join(", ")} – lager nytt.`);
        return null;
      }
      const privateKey = crypto.createPrivateKey(key);
      if (!parsed.checkPrivateKey(privateKey)) return null;
      const fingerprint = fingerprintOf(parsed);
      return { cert, key, fingerprint, parsed, reused: true };
    } catch {
      return null;
    }
  };

  const existing = reuse();
  if (existing) return existing;

  fs.mkdirSync(directory, { recursive: true });
  const created = createSelfSigned({ commonName: name, dns: needed.dns, ips: needed.ips, days });
  // Verify with Node's parser before trusting the hand-built DER.
  const parsed = new crypto.X509Certificate(created.cert);
  const privateKey = crypto.createPrivateKey(created.key);
  if (!parsed.checkPrivateKey(privateKey)) throw new Error("Generert TLS-nøkkel passer ikke til sertifikatet.");
  const publicKey = crypto.createPublicKey({ key: created.cert });
  if (!parsed.verify(publicKey)) throw new Error("Det selvsignerte TLS-sertifikatet kunne ikke verifiseres.");
  if (!parsed.subjectAltName) throw new Error("TLS-sertifikatet mangler Subject Alternative Name.");
  fs.writeFileSync(keyFile, created.key, { mode: 0o600 });
  fs.writeFileSync(certFile, created.cert);
  hardenKeyAcl(keyFile, log);
  log("info", `Nytt TLS-sertifikat for ${name} (${parsed.validTo}), SHA-256 ${created.fingerprint}`);
  return { cert: created.cert, key: created.key, fingerprint: created.fingerprint, parsed, reused: false };
}

/**
 * POSIX file modes are ignored on Windows, so the private key would inherit the
 * folder's permissions. Restrict it to the current user, best effort.
 */
function hardenKeyAcl(keyFile, log) {
  if (process.platform !== "win32") return;
  try {
    const user = process.env.USERNAME || os.userInfo().username;
    require("node:child_process").execFileSync("icacls",
      [keyFile, "/inheritance:r", "/grant:r", `${user}:F`],
      { windowsHide: true, stdio: "ignore" });
  } catch (error) {
    log("debug", `Kunne ikke stramme tilgangen til TLS-nøkkelen: ${error.message}`);
  }
}

module.exports = { ensureCertificate, fingerprintOf, compactFingerprint, createSelfSigned, certificateNames };
