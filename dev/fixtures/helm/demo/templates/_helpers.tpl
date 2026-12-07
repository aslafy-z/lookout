{{- define "demo.labels" -}}
app.kubernetes.io/name: {{ .Chart.Name }}
app.kubernetes.io/instance: {{ .Release.Name }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- with .Values.flux.name }}
helm.toolkit.fluxcd.io/name: {{ . }}
helm.toolkit.fluxcd.io/namespace: {{ $.Values.flux.namespace | default $.Release.Namespace }}
{{- end }}
{{- end }}
