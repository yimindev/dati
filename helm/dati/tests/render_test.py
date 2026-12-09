import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import unittest

import yaml


CHART = Path(__file__).resolve().parents[1]
MYSQL = {"url": "jdbc:mysql://db:3306/dati"}
H2 = {"h2": {"enabled": True}}


def render(values, *, succeeds=True):
    with TemporaryDirectory() as directory:
        file = Path(directory) / "values.json"
        file.write_text(json.dumps(values), encoding="utf-8")
        result = subprocess.run(
            ["helm", "template", "test", str(CHART), "-f", str(file)],
            text=True, capture_output=True, check=succeeds,
        )
    if not succeeds:
        return result
    return {(doc["kind"], doc["metadata"]["name"]): doc for doc in yaml.safe_load_all(result.stdout) if doc}


def pod(resources, release="test"):
    return resources["Deployment", release]["spec"]["template"]["spec"]


def env(container):
    return {item["name"]: item for item in container["env"]}


class HelmRenderTest(unittest.TestCase):
    def test_default_database_is_external_mysql_with_only_elasticsearch_storage(self):
        resources = render({"existingSecret": "installed-config", "database": MYSQL})
        app = pod(resources)
        app_container, = app["containers"]
        es, = pod(resources, "test-elasticsearch")["containers"]
        image = yaml.safe_load((CHART / "values.yaml").read_text(encoding="utf-8"))["image"]
        self.assertEqual(app_container["image"], f"{image['repository']}:{image['tag']}")
        self.assertEqual(app["initContainers"][0]["image"], app_container["image"])
        self.assertEqual(app_container["resources"]["limits"], {"cpu": "2", "memory": "4Gi"})
        self.assertEqual(app["nodeSelector"]["kubernetes.io/arch"], "amd64")
        self.assertNotIn("volumes", app)
        self.assertNotIn("volumeMounts", app_container)
        self.assertNotIn(("PersistentVolumeClaim", "test-db"), resources)
        variables = env(app_container)
        self.assertEqual(variables["SPRING_DATASOURCE_URL"]["value"], MYSQL["url"])
        self.assertEqual(variables["SPRING_DATASOURCE_USERNAME"]["value"], "dati")
        self.assertEqual(variables["SPRING_JPA_DATABASE_PLATFORM"]["value"], "org.hibernate.dialect.MySQLDialect")
        self.assertEqual(variables["SPRING_DATASOURCE_PASSWORD"]["valueFrom"]["secretKeyRef"],
                         {"name": "installed-config", "key": "SPRING_DATASOURCE_PASSWORD"})
        self.assertEqual(es["image"], "davyinsa/elasticsearch-ik:8.18.7")
        self.assertEqual(env(es)["ES_JAVA_OPTS"]["value"], "-Xms512m -Xmx512m")
        self.assertEqual(env(app_container)["SPRING_ELASTICSEARCH_URIS"]["value"], "http://test-elasticsearch:9200")
        self.assertEqual(env(app["initContainers"][0])["SPRING_ELASTICSEARCH_URIS"]["value"], "http://test-elasticsearch:9200")
        self.assertEqual(env(app_container)["DATI_ELASTICSEARCH_INDEX_ANALYZER"]["value"], "ik_max_word")
        self.assertEqual(env(app_container)["DATI_ELASTICSEARCH_SEARCH_ANALYZER"]["value"], "ik_smart")
        self.assertNotIn("storageClassName", resources["PersistentVolumeClaim", "test-elasticsearch-data"]["spec"])
        self.assertEqual(resources["Service", "test-elasticsearch"]["spec"]["type"], "ClusterIP")
        self.assertFalse(any(kind in {"ApisixRoute", "Secret"} for kind, _ in resources))

    def test_h2_requires_explicit_enablement_and_creates_a_database_claim(self):
        resources = render({"existingSecret": "config", "database": {**MYSQL, **H2}})
        claim = resources["PersistentVolumeClaim", "test-db"]
        self.assertNotIn("storageClassName", claim["spec"])
        self.assertEqual(claim["metadata"]["annotations"]["helm.sh/resource-policy"], "keep")
        app = pod(resources)
        self.assertEqual(app["volumes"][0]["persistentVolumeClaim"]["claimName"], "test-db")
        container, = app["containers"]
        self.assertEqual(container["volumeMounts"], [{"name": "database", "mountPath": "/app/db"}])
        variables = env(container)
        self.assertTrue(variables["SPRING_DATASOURCE_URL"]["value"].startswith("jdbc:h2:file:/app/db/dati"))
        self.assertEqual(variables["SPRING_DATASOURCE_USERNAME"]["value"], "sa")
        self.assertEqual(variables["SPRING_DATASOURCE_PASSWORD"]["value"], "")
        self.assertEqual(variables["SPRING_JPA_DATABASE_PLATFORM"]["value"], "org.hibernate.dialect.H2Dialect")

    def test_existing_claim_can_be_used_against_a_named_storage_class(self):
        resources = render({
            "existingSecret": "config",
            "database": H2,
            "persistence": {"existingClaim": "database-volume"},
            "elasticsearch": {"persistence": {"storageClassName": "fast"}},
        })
        self.assertNotIn(("PersistentVolumeClaim", "test-db"), resources)
        self.assertEqual(pod(resources)["volumes"][0]["persistentVolumeClaim"]["claimName"], "database-volume")
        self.assertEqual(resources["PersistentVolumeClaim", "test-elasticsearch-data"]["spec"]["storageClassName"], "fast")

    def test_external_elasticsearch_keeps_h2_and_omits_all_bundled_elasticsearch_resources(self):
        resources = render({
            "existingSecret": "config",
            "database": H2,
            "elasticsearch": {"enabled": False, "url": "https://search.example.com:9200", "username": "dati"},
        })
        self.assertEqual(set(resources), {("Deployment", "test"), ("Service", "test"),
                                          ("PersistentVolumeClaim", "test-db")})
        app = pod(resources)
        variables = env(app["containers"][0])
        init_variables = env(app["initContainers"][0])
        for env_name, value in {"SPRING_ELASTICSEARCH_URIS": "https://search.example.com:9200",
                                "SPRING_ELASTICSEARCH_USERNAME": "dati"}.items():
            self.assertEqual(variables[env_name]["value"], value)
            self.assertEqual(init_variables[env_name]["value"], value)
        self.assertEqual(variables["SPRING_ELASTICSEARCH_PASSWORD"]["valueFrom"]["secretKeyRef"],
                         {"name": "config", "key": "SPRING_ELASTICSEARCH_PASSWORD"})
        self.assertEqual(variables["DATI_ELASTICSEARCH_INDEX_ANALYZER"]["value"], "standard")
        self.assertEqual(variables["DATI_ELASTICSEARCH_SEARCH_ANALYZER"]["value"], "standard")

    def test_external_database_and_elasticsearch_do_not_create_claims(self):
        resources = render({
            "existingSecret": "config", "database": MYSQL,
            "persistence": {"existingClaim": "unused-h2-volume"},
            "elasticsearch": {"enabled": False, "url": "https://search.example.com/", "username": "dati"},
        })
        self.assertFalse(any(kind == "PersistentVolumeClaim" for kind, _ in resources))
        self.assertNotIn(("Deployment", "test-elasticsearch"), resources)
        app = pod(resources)
        self.assertNotIn("volumes", app)
        variables = env(app["containers"][0])
        self.assertEqual(variables["SPRING_DATASOURCE_URL"]["value"], "jdbc:mysql://db:3306/dati")
        self.assertEqual(variables["SPRING_DATASOURCE_PASSWORD"]["valueFrom"]["secretKeyRef"],
                         {"name": "config", "key": "SPRING_DATASOURCE_PASSWORD"})
        self.assertEqual(variables["SPRING_ELASTICSEARCH_URIS"]["value"], "https://search.example.com")

    def test_oidc_credentials_are_only_in_the_secret_and_apisix_routes_the_console(self):
        resources = render({
            "secrets": {"jwtSecret": "fixture" * 5, "elasticsearchPassword": "fixture-es", "oidcClientSecret": "fixture-oidc"},
            "database": MYSQL,
            "imagePullSecrets": [{"name": "registry"}],
            "config": {"oidc": {"enabled": True, "clientId": "console", "issuerUri": "https://id.example.com",
                                "redirectUri": "https://dati.example.com/auth/oidc/callback"}},
            "apisixRoute": {"enabled": True, "host": "dati.example.com"},
        })
        app = pod(resources)
        self.assertEqual(app["imagePullSecrets"], [{"name": "registry"}])
        self.assertNotIn("fixture-oidc", json.dumps(app))
        self.assertEqual(env(app["containers"][0])["OIDC_CLIENT_SECRET"]["valueFrom"]["secretKeyRef"],
                         {"name": "test-config", "key": "OIDC_CLIENT_SECRET"})
        self.assertNotIn("OIDC_PROVIDER_HINT", env(app["containers"][0]))
        self.assertNotIn("OIDC_EXTEND_PARAMS", env(app["containers"][0]))
        self.assertEqual(resources["Secret", "test-config"]["stringData"]["OIDC_CLIENT_SECRET"], "fixture-oidc")
        route, = resources["ApisixRoute", "test"]["spec"]["http"]
        self.assertEqual(route["match"]["paths"], ["/*"])
        self.assertEqual(route["backends"], [{"serviceName": "test", "servicePort": 8085}])

    def test_oidc_extension_parameters_are_serialized_for_the_server(self):
        parameters = {"provider_hint": "dingtalk", "login_hint": "a+b & team"}
        resources = render({"existingSecret": "config", "database": MYSQL, "config": {"oidc": {
            "enabled": True, "clientId": "console", "issuerUri": "https://id.example.com",
            "redirectUri": "https://dati.example.com/auth/oidc/callback", "oidc_extend_params": parameters,
        }}})
        variables = env(pod(resources)["containers"][0])
        self.assertEqual(json.loads(variables["OIDC_EXTEND_PARAMS"]["value"]), parameters)

    def test_configuration_errors_stop_rendering(self):
        for values, expected in [
            ({"database": MYSQL}, "secrets.jwtSecret"),
            ({"existingSecret": "config"}, "database.url"),
            ({"existingSecret": "config", "database": MYSQL, "elasticsearch": {"enabled": False}}, "elasticsearch.url"),
            ({"existingSecret": "config", "database": MYSQL, "config": {"oidc": {"enabled": True}}}, "config.oidc.clientId"),
            ({"existingSecret": "config", "database": MYSQL, "apisixRoute": {"enabled": True}}, "apisixRoute.host"),
        ]:
            with self.subTest(expected=expected):
                result = render(values, succeeds=False)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(expected, result.stderr)


if __name__ == "__main__":
    unittest.main()
