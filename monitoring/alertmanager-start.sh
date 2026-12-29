#!/bin/sh
# Starts Alertmanager. Its configuration cannot read environment variables, so it
# is written here from the shop's own mail settings: alerts go to ALERT_EMAIL_TO.
# Without them alerts are only listed on Alertmanager's page (port 9093).
set -eu
umask 077

DATA=/alertmanager
CONFIG="$DATA/config.yml"

# A value as a YAML string: in single quotes, with the quotes inside it doubled.
yaml() { printf "'%s'" "$(printf '%s' "$1" | sed "s/'/''/g")"; }

if [ -n "${ALERT_EMAIL_TO:-}" ] && [ -n "${MAIL_HOST:-}" ]; then
  {
    echo "global:"
    echo "  smtp_smarthost: $(yaml "$MAIL_HOST:${MAIL_PORT:-587}")"
    if [ -n "${MAIL_USERNAME:-}" ]; then
      printf '%s' "${MAIL_PASSWORD:-}" > "$DATA/mail-password"
      echo "  smtp_from: $(yaml "$MAIL_USERNAME")"
      echo "  smtp_auth_username: $(yaml "$MAIL_USERNAME")"
      echo "  smtp_auth_password_file: $DATA/mail-password"
    else
      # A mail catcher on the developer's machine: no account, no TLS.
      echo "  smtp_from: alerts@localhost"
      echo "  smtp_require_tls: false"
    fi
    cat <<EOF
route:
  receiver: email
  group_by: ['alertname']
  group_wait: 30s
  group_interval: 5m
  repeat_interval: 12h
receivers:
  - name: email
    email_configs:
      - to: $(yaml "$ALERT_EMAIL_TO")
        send_resolved: true
        headers:
          Subject: '[Shop] {{ if eq .Status "firing" }}ALERT{{ else }}OK again{{ end }}: {{ .CommonLabels.alertname }}'
EOF
  } > "$CONFIG"
  echo "alerts go by email"
else
  printf 'route:\n  receiver: nobody\nreceivers:\n  - name: nobody\n' > "$CONFIG"
  echo "WARNING: ALERT_EMAIL_TO or the mail server is not set: alerts are delivered to nobody" >&2
fi

exec /bin/alertmanager --config.file="$CONFIG" --storage.path="$DATA" --web.external-url=http://localhost:9093
