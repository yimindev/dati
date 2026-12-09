{{- define "dati.name" -}}
{{- .Release.Name | trunc 44 | trimSuffix "-" -}}
{{- end -}}

{{- define "dati.elasticsearchName" -}}
{{- printf "%s-elasticsearch" (include "dati.name" .) -}}
{{- end -}}

{{- define "dati.labels" -}}
app.kubernetes.io/name: {{ .Chart.Name | quote }}
app.kubernetes.io/instance: {{ .Release.Name | quote }}
{{- end -}}

{{- define "dati.selector" -}}
{{ include "dati.labels" . }}
app.kubernetes.io/component: {{ .component | quote }}
{{- end -}}

{{- define "dati.secretName" -}}
{{- default (printf "%s-config" (include "dati.name" .)) .Values.existingSecret -}}
{{- end -}}

{{- define "dati.databaseClaim" -}}
{{- default (printf "%s-db" (include "dati.name" .)) .Values.persistence.existingClaim -}}
{{- end -}}

{{- define "dati.elasticsearchClaim" -}}
{{- default (printf "%s-data" (include "dati.elasticsearchName" .)) .Values.elasticsearch.persistence.existingClaim -}}
{{- end -}}

{{- define "dati.elasticsearchEnv" -}}
- name: SPRING_ELASTICSEARCH_URIS
  {{- if .Values.elasticsearch.enabled }}
  value: {{ printf "http://%s:9200" (include "dati.elasticsearchName" .) | quote }}
  {{- else }}
  value: {{ required "elasticsearch.url is required when elasticsearch.enabled is false" .Values.elasticsearch.url | trimSuffix "/" | quote }}
  {{- end }}
- name: SPRING_ELASTICSEARCH_USERNAME
  value: {{ ternary "elastic" .Values.elasticsearch.username .Values.elasticsearch.enabled | quote }}
- name: SPRING_ELASTICSEARCH_PASSWORD
  valueFrom:
    secretKeyRef:
      name: {{ include "dati.secretName" . }}
      key: SPRING_ELASTICSEARCH_PASSWORD
{{- end -}}
