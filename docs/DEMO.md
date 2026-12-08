# Faculty demonstration

Use a fresh packaged fictional demo from the [README](../README.md). The default accounts are `manager`, `worker`, `supervisor`, `sales`, `inventory`, `dispatch` and `executive`. They all use the fiction-only password `forgeflow-demo`. The manager handles the Finance action in this fixture. The specialist Finance and Quality permission boundaries have separate API tests.

## Routed factory walkthrough

1. Open the demo as manager. In **Factory setup**, enter a fictional profile for Apex Aluminium Works, add the ASSEMBLY and NESTING skills and give Ravi the ASSEMBLY qualification. Add the assembly bench with NESTING as its primary capability and ASSEMBLY as an additional capability.
2. In **Products**, publish Apex frame with two 900 mm AL-30 components per unit, grade 6063 and profile 30 MM TUBE. Add CUT for eight minutes per unit and ASSEMBLE for five minutes, with CUT as its predecessor.
3. In **Orders**, create a two-unit enquiry for Fictional Frame Buyer at ₹5,000 and a one-unit enquiry for Fictional Annex Buyer at ₹3,000. Calculate each quote, approve it and record customer acceptance. Use the future fixture dates in the script or choose valid future dates.
4. In **Procurement**, add a supplier and a ₹600 specification for compatible 6,000 mm bars. Check Order #1 and verify the packing check needs one additional 6,000 mm bar. Request two bars including a spare, approve the purchase and record the supplier reference. Sign in as Inventory, record the inspected receipt and verify two of two units were accepted. Sign in as manager and rerun the check for Order #1. It should now show that unreserved compatible stock can satisfy the order.
5. Sign in as manager and select both orders. Review **Proposed stock and cuts** and **Proposed operation slots**. One bar contains four cuts for the first order and two for the second. Confirm and publish. Report Machine #1 unavailable and review and approve the repair. The proposal moves affected work and preserves the shared material dependency.
6. Sign in as Worker for the first cutting operation. Start it and measure both orders' outputs on the shared bar. Six 900 mm cuts plus 18 mm loss and a 582 mm reusable tail reconcile the 6,000 mm source. Complete the first job and attempt its assembly to see the dependency conflict. The supervisor executes the other assigned cutting job. Ravi can then finish the first order's ASSEMBLE operation with cumulative progress of two.
7. Configure an inspection criterion as manager. As Supervisor, accept one frame and send the other to rework. Record rework and re-inspect the second unit. As Dispatch, reserve and release one accepted unit under `SHIP-BROWSER` and record its actual delivery.
8. Back as manager, issue `INV-BROWSER` for the delivered unit and apply a ₹750 payment. Verify ₹1,750 outstanding and ₹361.20 actual material charged to Order #1. Review separately recorded labour and machine costs.
9. As Executive, load a period covering the invoice date. Check revenue and the invoiced order contribution, then save a hypothetical order in **Sandbox** using the spare bar. Inspect the verified shortlist, reopen the saved result and replay its captured inputs. Verify that the recomputed decision matches. The second live order can remain in production.

## Browser replay

Start a fresh packaged demo with the replay clock enabled, then run the workflow in an isolated Chromium session. The clock control is available only to the factory manager in the opt-in demo profile. From the repository root:

```sh
java -jar backend/target/forgeflow-0.1.0-SNAPSHOT.jar --spring.profiles.active=demo --forgeflow.demo.clock-control=true
```

```sh
playwright-cli -s=forgeflow-faculty open http://127.0.0.1:8080
playwright-cli -s=forgeflow-faculty run-code --filename=frontend/verification/faculty-workflow.js
playwright-cli -s=forgeflow-faculty close
```

To exercise a measured exception, start a fresh replay server and open `http://127.0.0.1:8080/?replacement` in the Playwright session before running the same script. The worker measures one 850 mm side as rejected. The manager reviews and reserves one compatible replacement, then the worker measures the accepted 900 mm replacement. The order's net material cost becomes ₹446.49.

For the order lifecycle variant, open `http://127.0.0.1:8080/?lifecycle` with a fresh replay server. The manager completes the remaining shipment, settles both invoices, closes the fulfilled order and cancels a separate unstarted enquiry.

Restart the fictional demo before replaying the same fixture. `frontend/verification/receipt-reload.js` separately drops a committed warehouse receipt response and checks that a browser reload safely resubmits the original operation.

## Cut-to-length comparison

The simple piece-order workflow remains available. Combining three 3,400 mm pieces and three 2,500 mm pieces on 6,000 mm stock with 3 mm kerf uses three bars. Separate runs use five. Compare first fit, best fit and bounded exact identical-stock packing in the **Cutting planner**. [Reproducible benchmarks](BENCHMARK_REPORT.md)
