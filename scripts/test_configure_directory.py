"""Exercise the operator's directory setup without administrative credentials."""
import copy
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch

from configure_directory import (ADMIN_ROLE, ADMIN_SCOPE, BROWSER_FLOW, CLIENT, FLOWS, HARDENING, RESET_FLOW, SETTINGS, SetupError,
                                 configure, endpoints, expected_shape, flow_shape, Kcadm, smtp_settings, write_private)


class Realm:
    def __init__(self):
        self.clients = {"realm-management": {"id": "management-id", "clientId": "realm-management"}}
        self.profile = {"attributes": [{"name": "email", "required": {"roles": ["user"]}}], "groups": [{"name": "common"}]}
        self.profile["attributes"].extend([{"name": name, "permissions": {"view": ["admin", "user"], "edit": ["admin", "user"]}}
                                           for name in ("username", "firstName")])
        self.settings = {"realm": "industrial", "editUsernameAllowed": True, "registrationEmailAsUsername": False}
        self.idps = []
        self.roles = []
        self.writes = []
        self.realm_roles = [{"name": "default-roles-industrial"}]
        self.flows = {"browser": []}
        self.top = ["browser"]
        self.configs = {}
        self.ids = 0
        self.version = "26.8.4"
        self.scopes = [{"id": "profile-id", "name": "profile"}, {"id": "admin-scope-id", "name": ADMIN_SCOPE}]
        self.client_scopes = [{"id": "profile-id", "name": "profile"}]

    def new_id(self):
        self.ids += 1
        return "id-" + str(self.ids)

    def rows(self, alias, level=0):
        result = []
        for item in self.flows[alias]:
            if "sub" in item:
                result.append({"id": item["id"], "displayName": item["sub"], "authenticationFlow": True, "level": level,
                               "index": len(result), "requirement": item["requirement"]})
                result.extend(self.rows(item["sub"], level + 1))
            else:
                row = {"id": item["id"], "providerId": item["providerId"], "level": level, "index": len(result),
                       "requirement": item["requirement"]}
                if "config" in item:
                    row["authenticationConfig"] = item["config"]
                result.append(row)
        return result

    def authentication(self, command, path, data):
        parts = path.split("/")
        if path == "authentication/flows":
            if command == "get":
                return [{"alias": alias} for alias in self.top]
            self.top.append(data["alias"])
            self.flows[data["alias"]] = []
            return
        if parts[1] == "flows" and parts[3:] == ["executions"]:
            if command == "get":
                return self.rows(parts[2])
            assert {"level", "index", "id"} <= set(data), data
            item = next(i for flow in self.flows.values() for i in flow if i["id"] == data["id"])
            item["requirement"] = data["requirement"]
            return
        if parts[1] == "flows" and parts[3:] == ["executions", "flow"]:
            self.flows[parts[2]].append({"id": self.new_id(), "sub": data["alias"], "requirement": "DISABLED"})
            self.flows[data["alias"]] = []
            return
        if parts[1] == "flows" and parts[3:] == ["executions", "execution"]:
            self.flows[parts[2]].append({"id": self.new_id(), "providerId": data["provider"], "requirement": "DISABLED"})
            return
        if parts[1] == "executions" and parts[3:] == ["config"]:
            item = next(i for flow in self.flows.values() for i in flow if i["id"] == parts[2])
            item["config"] = self.new_id()
            self.configs[item["config"]] = data
            return
        if parts[1] == "config":
            return self.configs[parts[2]]
        raise AssertionError((command, path))

    def call(self, command, path, *, query=None, data=None):
        if command != "get":
            self.writes.append((command, path))
        if path.startswith("authentication/"):
            return self.authentication(command, path, data)
        if path == "roles":
            if command == "get":
                return copy.deepcopy(self.realm_roles)
            self.realm_roles.append(data)
            return
        if path == "identity-provider/instances":
            return self.idps
        if path == "serverinfo":
            return {"systemInfo": {"version": self.version}}
        if path == "client-scopes":
            return self.scopes
        if path == "clients/dedicated-id/default-client-scopes":
            return self.client_scopes
        if path == "clients/dedicated-id/default-client-scopes/admin-scope-id" and command == "update":
            self.client_scopes = self.client_scopes + [self.scopes[1]]
            return
        if path == "realms/industrial":
            if command == "get":
                return self.settings.copy()
            self.settings.update(data)
            return
        if path == "clients" and command == "get":
            row = self.clients.get(query.split("=", 1)[1])
            return [copy.deepcopy(row)] if row else []
        if path == "clients" and command == "create":
            self.clients[CLIENT] = dict(data, id="dedicated-id")
            return
        if path == "clients/dedicated-id":
            return self.clients[CLIENT].copy()
        if path == "clients/dedicated-id/client-secret":
            return {"value": self.clients[CLIENT]["secret"]}
        if path == "clients/dedicated-id/service-account-user":
            return {"id": "service-id", "username": "service-account-" + CLIENT, "serviceAccountClientId": CLIENT}
        if path == "clients/management-id/roles/manage-users":
            return {"id": "manage-id", "name": "manage-users", "clientRole": True, "containerId": "management-id"}
        if path == "users/service-id/role-mappings/clients/management-id":
            if command == "get":
                return self.roles.copy()
            self.roles.extend(data)
            return
        if path == "users/profile":
            if command == "get":
                return copy.deepcopy(self.profile)
            self.profile = copy.deepcopy(data)
            return
        raise AssertionError((command, path))


class DirectorySetupTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)
        self.realm = Realm()
        self.check = Mock()
        if os.name == "nt":
            # The live installer uses Linux 0600 files and rename. Exercise reconciliation on Windows as well.
            writer = patch("configure_directory.write_private", lambda path, data: path.write_text(data, encoding="utf-8"))
            writer.start()
            self.addCleanup(writer.stop)

    def run_setup(self, **options):
        configure(self.realm, self.folder, "http://127.0.0.1:8080/auth", "http://127.0.0.1:8080/auth/realms/industrial", self.check, **options)

    def test_repeat_preserves_client_secret_required_fields_and_other_groups(self):
        original_profile = copy.deepcopy(self.realm.profile)
        self.run_setup()
        output = self.folder / "directory.env"
        self.assertTrue(output.is_file())
        if os.name == "posix":
            self.assertEqual(0o600, output.stat().st_mode & 0o777)
        self.assertEqual(original_profile["attributes"][0], self.realm.profile["attributes"][0])
        self.assertEqual(original_profile["groups"], self.realm.profile["groups"])
        self.assertEqual(["manage-users"], [r["name"] for r in self.realm.roles])
        self.assertEqual(["admin"], self.realm.profile["attributes"][-1]["permissions"]["edit"])
        # P0.4: o titular não troca o próprio login, e o realm exige HTTPS fora da rede local.
        self.assertEqual(["admin"], self.realm.profile["attributes"][1]["permissions"]["edit"])
        self.assertEqual("external", self.realm.settings["sslRequired"])
        previous = output.read_bytes()
        first_writes = self.realm.writes.copy()
        self.run_setup()
        self.assertEqual(first_writes, self.realm.writes)
        self.assertEqual(previous, output.read_bytes())
        self.assertEqual(2, self.check.call_count)

    def test_explicit_opt_in_allows_admin_login_edit_and_preserves_holder_restrictions(self):
        self.realm.settings["editUsernameAllowed"] = False
        original = copy.deepcopy(self.realm.profile)
        with self.assertRaisesRegex(SetupError, "enable-admin-login-edit"):
            self.run_setup()
        self.assertFalse(self.realm.writes)
        self.run_setup(enable_login_edit=True)
        self.assertTrue(self.realm.settings["editUsernameAllowed"])
        name = self.realm.profile["attributes"][1]
        self.assertEqual(["admin"], name["permissions"]["edit"])
        self.assertEqual(original["attributes"][1]["permissions"]["view"], name["permissions"]["view"])
        self.assertEqual(original["attributes"][0], self.realm.profile["attributes"][0])
        self.assertEqual(original["attributes"][2], self.realm.profile["attributes"][2])
        self.assertLess(self.realm.writes.index(("update", "users/profile")), self.realm.writes.index(("update", "realms/industrial")))
        writes = self.realm.writes.copy()
        self.run_setup()
        self.assertEqual(writes, self.realm.writes)

    def test_incompatible_login_or_self_registration_requires_policy_review(self):
        self.realm.settings["editUsernameAllowed"] = False
        for setting in ("registrationEmailAsUsername", "registrationAllowed"):
            self.realm.settings[setting] = True
            with self.assertRaises(SetupError):
                self.run_setup(enable_login_edit=True)
            self.realm.settings[setting] = False
        self.realm.idps = [{"enabled": True}]
        with self.assertRaises(SetupError):
            self.run_setup(enable_login_edit=True)
        self.realm.idps = []
        self.realm.profile["attributes"][2]["permissions"]["edit"] = ["user"]
        with self.assertRaises(SetupError):
            self.run_setup(enable_login_edit=True)
        self.assertFalse(self.realm.writes)

    def test_existing_untrusted_client_and_foreign_file_are_preserved(self):
        self.realm.clients[CLIENT] = dict(SETTINGS, id="dedicated-id", secret="unrelated-client-secret" * 2)
        with self.assertRaisesRegex(SetupError, "titularidade"):
            self.run_setup()
        self.assertFalse(self.realm.writes)
        self.realm.clients.pop(CLIENT)
        dest = self.folder / "directory.env"
        dest.write_text("SPRING_DATASOURCE_URL=keep-this\n")
        dest.chmod(0o600)
        with self.assertRaisesRegex(SetupError, "desconhecido"):
            self.run_setup()
        self.assertEqual("SPRING_DATASOURCE_URL=keep-this\n", dest.read_text())
        self.assertFalse(self.realm.writes)

    def test_adopts_dedicated_client_already_authorized_without_adding_a_role(self):
        prior = "known-service-credential" * 2
        self.realm.clients[CLIENT] = dict(SETTINGS, id="dedicated-id", secret=prior)
        self.realm.roles = [{"id": "manage-id", "name": "manage-users"}]
        self.run_setup()
        setup = [write for write in self.realm.writes if not write[1].startswith(("authentication/", "roles", "clients/"))]
        self.assertEqual([("update", "users/profile"), ("update", "realms/industrial"), ("update", "realms/industrial")], setup)
        self.assertEqual(HARDENING, {key: self.realm.settings[key] for key in HARDENING})
        writes = self.realm.writes.copy()
        self.run_setup()
        self.assertEqual(writes, self.realm.writes)
        self.assertEqual(prior, self.check.call_args[0][3])

    def test_incompatible_client_and_profile_refused_without_grant(self):
        self.realm.profile["attributes"].append({"name": "erpAccountId", "permissions": {"edit": ["user"]}})
        with self.assertRaises(SetupError):
            self.run_setup()
        self.assertFalse(self.realm.writes)
        self.realm.profile["attributes"].pop()
        self.run_setup()
        self.realm.clients[CLIENT]["publicClient"] = True
        self.realm.roles.clear()
        with self.assertRaises(SetupError):
            self.run_setup()
        self.assertFalse(self.realm.roles)

    def test_administrators_answer_otp_at_login_and_after_password_recovery(self):
        self.run_setup()
        self.assertIn(ADMIN_ROLE, [role["name"] for role in self.realm.realm_roles])
        self.assertEqual((BROWSER_FLOW, RESET_FLOW), (self.realm.settings["browserFlow"], self.realm.settings["resetCredentialsFlow"]))
        for alias in (BROWSER_FLOW, RESET_FLOW):
            shape = flow_shape(self.realm, alias)
            self.assertEqual(expected_shape(FLOWS[alias]), shape)
            # Só a condição de papel abre o OTP obrigatório; o OTP vem logo depois dela, no mesmo subfluxo.
            role = shape.index((shape[0][0] + (1 if alias == BROWSER_FLOW else 0) + 1, "conditional-user-role", "REQUIRED",
                                {"condUserRole": ADMIN_ROLE, "negate": "false"}))
            self.assertEqual("auth-otp-form", shape[role + 1][1])
            self.assertEqual("CONDITIONAL", shape[role - 1][2])
        self.assertEqual(("reset-password", "REQUIRED"), flow_shape(self.realm, RESET_FLOW)[2][1:3])

    def test_a_login_flow_edited_by_hand_is_reported_not_overwritten(self):
        self.realm.flows[BROWSER_FLOW] = [{"id": "manual", "providerId": "auth-username-password-form", "requirement": "REQUIRED"}]
        self.realm.top.append(BROWSER_FLOW)
        with self.assertRaisesRegex(SetupError, BROWSER_FLOW):
            self.run_setup()
        self.assertNotIn("browserFlow", self.realm.settings)
        self.assertEqual(1, len(self.realm.flows[BROWSER_FLOW]))

    def test_retry_after_check_failure_does_not_publish_env_or_rotate_secret(self):
        self.check.side_effect = ValueError("unavailable")
        with self.assertRaises(ValueError):
            self.run_setup()
        self.assertFalse((self.folder / "directory.env").exists())
        original = self.realm.clients[CLIENT]["secret"]
        self.check.side_effect = None
        self.run_setup()
        self.assertEqual(original, self.realm.clients[CLIENT]["secret"])
        self.assertFalse((self.folder / "directory.pending").exists())

    def test_recovers_deleted_dedicated_client_only_for_its_original_realm(self):
        self.run_setup()
        secret = self.realm.clients.pop(CLIENT)["secret"]
        self.realm.roles.clear()
        with self.assertRaises(SetupError):
            configure(self.realm, self.folder, "http://127.0.0.1:8080/auth", "http://127.0.0.1:8080/auth/realms/another", self.check)
        self.assertNotIn(CLIENT, self.realm.clients)
        self.run_setup()
        self.assertEqual(secret, self.realm.clients[CLIENT]["secret"])
        self.assertEqual(["manage-users"], [role["name"] for role in self.realm.roles])

    def test_mailbox_file_turns_on_password_recovery_without_quoting_the_password(self):
        text = "# caixa\nhost=smtp.hostinger.com\nport=465\nfrom=nao-responda@example.test\nuser=nao-responda@example.test\npassword=s3gredo=com=igual\n"
        smtp = smtp_settings(text)
        self.assertEqual(("true", "false", "s3gredo=com=igual", "ERP Industrial"),
                         (smtp["ssl"], smtp["starttls"], smtp["password"], smtp["fromDisplayName"]))
        starttls = smtp_settings(text.replace("port=465", "port=587"))
        self.assertEqual(("false", "true"), (starttls["ssl"], starttls["starttls"]))
        self.run_setup()
        self.assertNotIn("resetPasswordAllowed", self.realm.settings)
        self.run_setup(smtp=smtp)
        self.assertTrue(self.realm.settings["resetPasswordAllowed"])
        self.assertEqual("smtp.hostinger.com", self.realm.settings["smtpServer"]["host"])
        for bad in (text.replace("port=465", "port=x"), text.replace("host=smtp.hostinger.com\n", ""), "s3gredo", text + "extra=1\n",
                    text.replace("from=nao-responda@example.test", "from=sem-arroba")):
            with self.assertRaises(SetupError) as failure:
                smtp_settings(bad)
            self.assertNotIn("s3gredo", str(failure.exception))

    def test_password_recovery_needs_a_server_with_the_reset_link_fix(self):
        smtp = {"host": "smtp.example.test"}
        for version in ("26.0.0", "26.4.14", "26.5.0", "26.5.9", "26.6.5", "26.7.0", "26.7.1", "25.0.6", "9.9.9", "", None, "nightly",
                        "26.8", "26.7.2-SNAPSHOT"):
            with self.subTest(version=version):
                self.realm.version = version
                with self.assertRaisesRegex(SetupError, "Esqueceu sua senha"):
                    self.run_setup(smtp=smtp)
                self.assertFalse(self.realm.writes)
                self.assertNotIn("resetPasswordAllowed", self.realm.settings)
        for version in ("26.4.15", "26.4.20", "26.6.6", "26.7.2", "26.8.4", "26.10.0", "27.0.0"):
            with self.subTest(version=version):
                self.realm = Realm()
                self.folder = Path(tempfile.mkdtemp(dir=self.temp.name))
                self.realm.version = version
                self.run_setup(smtp=smtp)
                self.assertTrue(self.realm.settings["resetPasswordAllowed"])

    def test_without_the_mailbox_an_older_server_is_still_configured(self):
        self.realm.version = "26.6.1"
        self.run_setup()
        self.assertNotIn("resetPasswordAllowed", self.realm.settings)

    def test_the_service_client_gets_the_admin_api_scope_when_the_server_has_it(self):
        assign = ("update", "clients/dedicated-id/default-client-scopes/admin-scope-id")
        self.run_setup()
        self.assertEqual(1, self.realm.writes.count(assign))
        self.run_setup()
        self.assertEqual(1, self.realm.writes.count(assign))
        self.realm = Realm()
        self.folder = Path(tempfile.mkdtemp(dir=self.temp.name))
        self.realm.scopes = self.realm.scopes[:1]
        self.run_setup()
        self.assertNotIn(assign, self.realm.writes)

    def test_a_private_file_held_for_an_instant_is_still_written(self):
        held = [PermissionError("aberto por outro processo")]
        real = os.replace

        def replace(source, target):
            if held:
                raise held.pop()
            real(source, target)

        with tempfile.TemporaryDirectory() as folder, patch("configure_directory.os.replace", replace):
            write_private(Path(folder) / "segredo", "x\n")
            self.assertEqual(["segredo"], os.listdir(folder))

    def test_endpoint_mapping_and_commands_never_put_secret_in_argv(self):
        self.assertEqual("https://mundoeduk.lufan.com.br/auth/realms/industrial",
                         endpoints("http://127.0.0.1:38081/auth", "industrial"))
        self.assertEqual("https://staging.mundoeduk.lufan.com.br/auth/realms/industrial",
                         endpoints("http://127.0.0.1:38181/auth", "industrial"))
        for server in ["http://other.test/auth", "http://u:p@127.0.0.1:8080/auth", "https://example.test/auth?x=1"]:
            with self.assertRaises(SetupError):
                endpoints(server, "industrial")
        for realm in ("../master", "master"):
            with self.assertRaises(SetupError):
                endpoints("http://127.0.0.1:8080/auth", realm)
        with self.assertRaises(SetupError):
            endpoints("http://127.0.0.1:38081/auth", "other")
        with self.assertRaises(SetupError):
            endpoints("http://127.0.0.1:38181/auth", "other")
        with patch("configure_directory.subprocess.run") as execute:
            execute.return_value = Mock(returncode=1, stdout="", stderr="sensitive")
            with self.assertRaisesRegex(SetupError, "kcadm") as failure:
                Kcadm("kcadm", None, "http://127.0.0.1:8080/auth", "industrial").call("create", "clients", data={"secret": "sensitive"})
            args, kwargs = execute.call_args
            self.assertNotIn("sensitive", str(args))
            self.assertNotIn("sensitive", str(failure.exception))
            self.assertEqual("sensitive", json.loads(kwargs["input"])["secret"])


if __name__ == "__main__":
    unittest.main()
