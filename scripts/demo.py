#!/usr/bin/env python3
"""Run the M1 API flow against a fresh, local dev instance."""
import getpass
import http.cookiejar
import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.getenv("AFTER_SALES_URL", "http://127.0.0.1:8080").rstrip("/")
if urllib.parse.urlsplit(BASE).hostname not in {"127.0.0.1", "localhost", "::1"}:
    raise SystemExit("Demo is restricted to a loopback application.")
PASSWORD = os.getenv("DEMO_PASSWORD") or getpass.getpass("本地演示口令：")

class Browser:
    def __init__(self):
        self.client = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar())
        )

    def call(self, path, data=None, form=False, key=None):
        headers = {}
        if data is not None:
            csrf = self.call("/auth/csrf")
            headers[csrf["headerName"]] = csrf["token"]
            headers["Content-Type"] = "application/x-www-form-urlencoded" if form else "application/json"
            data = (urllib.parse.urlencode(data) if form else json.dumps(data)).encode()
        if key:
            headers["Idempotency-Key"] = key
        request = urllib.request.Request(BASE + "/api/v1" + path, data=data, headers=headers)
        try:
            with self.client.open(request, timeout=5) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            raise SystemExit(f"{path}: HTTP {error.code} {error.read().decode()}") from error

    def login(self, user):
        return self.call("/auth/login", {"username": user, "password": PASSWORD}, form=True)

def main():
    buyer, staff = Browser(), Browser()
    buyer.login("a1")
    staff.login("s1")
    items = buyer.call("/orders/1001")["items"]
    item = items[0]["id"]
    case = buyer.call("/after-sales", {"orderItemId": item, "reasonCode": "NOT_NEEDED", "remark": "本地演示"},
                      key="m1-local-1001")
    print(f"工单 {case['id']}：{case['status']}")
    approved = staff.call(f"/staff/after-sales/{case['id']}/decision",
                          {"decision": "APPROVE", "expectedVersion": case["version"]})
    assert approved["status"] == "REFUND_PENDING"
    print("审批通过：待退款")
    for _ in range(40):
        current = buyer.call(f"/after-sales/{case['id']}")
        if current["status"] == "REFUNDED":
            print(f"模拟退款完成：{current['refundNo']}，{current['amountMinor']} {current['currency']} 最小货币单位")
            return
        if current["status"] == "REFUND_REVIEW":
            raise SystemExit("模拟退款需要核查。")
        time.sleep(0.25)
    raise SystemExit("未在 10 秒内看到退款完成。")

if __name__ == "__main__":
    main()
