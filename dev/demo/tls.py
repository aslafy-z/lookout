"""The certificates of the Secrets a Certificate of cert-manager names. The homelab runs no
cert-manager, so its Secrets hold no certificate, and the hosts served with them would read as
without one."""
import base64
import subprocess
from datetime import datetime


def add(data):
    """Each Secret held that a Certificate names gets one for the names and the dates of that
    Certificate, signed by a key that is thrown away. One made by an earlier run is kept."""
    secrets = {(s["metadata"]["namespace"], s["metadata"]["name"]): s for s in data["lists"].get("v1/secrets", [])}
    for certificate in data["lists"].get("cert-manager.io/v1/certificates", []):
        secret = secrets.get((certificate["metadata"]["namespace"], certificate["spec"]["secretName"]))
        if secret is None:
            continue
        names, status = certificate["spec"]["dnsNames"], certificate["status"]
        held = base64.b64decode(secret["data"].get("tls.crt", ""))
        if not made_for(held, names, status):
            held = made(names, status)
        secret["type"] = "kubernetes.io/tls"
        secret["data"]["tls.crt"] = base64.b64encode(held).decode()
    return data


def when(status, field):
    return datetime.fromisoformat(status[field].replace("Z", "+00:00")).strftime("%Y%m%d%H%M%SZ")


def made(names, status):
    command = ["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256", "-nodes", "-keyout", "/dev/null", "-subj", f"/CN={names[0]}"]
    command += ["-addext", "subjectAltName=" + ",".join(f"DNS:{n}" for n in names), "-not_before", when(status, "notBefore"), "-not_after", when(status, "notAfter")]
    return subprocess.run(command, check=True, capture_output=True).stdout


def made_for(pem, names, status):
    """Whether [pem] is a certificate for [names] and the dates of [status]."""
    command = ["openssl", "x509", "-noout", "-startdate", "-enddate", "-dateopt", "iso_8601", "-ext", "subjectAltName"]
    read = subprocess.run(command, input=pem, capture_output=True)
    text = read.stdout.decode()
    dates = [datetime.fromisoformat(status[f].replace("Z", "+00:00")).strftime("%Y-%m-%d %H:%M:%SZ") for f in ("notBefore", "notAfter")]
    return read.returncode == 0 and all(d in text for d in dates) and ", ".join(f"DNS:{n}" for n in names) in text
