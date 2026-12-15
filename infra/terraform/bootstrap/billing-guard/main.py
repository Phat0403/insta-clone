"""Hard spending cap: unlinks billing from the project once real money is charged.

Budgets only alert; they never stop spending. The "net" budget (spend after credits) publishes
every update to a Pub/Sub topic that triggers this function. When the net cost passes the budget
amount, billing is removed from the project, which stops every billable resource in it (VMs stop,
Cloud SQL stops; data is kept for a while). Re-link billing in the console to restore it.
"""

import base64
import json
import os

import functions_framework
from googleapiclient import discovery

PROJECT_ID = os.environ["PROJECT_ID"]
BUDGET_NAME = os.environ["BUDGET_NAME"]


def over_budget(notification: dict) -> bool:
    """True only for the guarded budget, once its cost is above its amount."""
    if notification.get("budgetDisplayName") != BUDGET_NAME:
        return False
    return float(notification["costAmount"]) > float(notification["budgetAmount"])


@functions_framework.cloud_event
def stop_billing(event):
    notification = json.loads(base64.b64decode(event.data["message"]["data"]))
    cost = notification.get("costAmount")
    budget = notification.get("budgetAmount")
    if notification.get("budgetDisplayName") != BUDGET_NAME:
        print(f"Ignored: not the guarded budget ({notification.get('budgetDisplayName')}).")
        return
    if not over_budget(notification):
        print(f"Under the cap: real spend {cost} <= {budget}.")
        return

    billing = discovery.build("cloudbilling", "v1", cache_discovery=False)
    name = f"projects/{PROJECT_ID}"
    if not billing.projects().getBillingInfo(name=name).execute().get("billingEnabled"):
        print("Billing is already disabled.")
        return
    billing.projects().updateBillingInfo(name=name, body={"billingAccountName": ""}).execute()
    print(f"Billing DISABLED for {PROJECT_ID}: real spend {cost} passed the cap {budget}.")
