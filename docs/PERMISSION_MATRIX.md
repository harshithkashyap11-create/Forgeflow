# Week 6 permission matrix

This matrix specifies the intended milestone policy; the prototype does not yet implement all of it. Every identity and department must come from the authenticated employee account, never a request field. Deny by default. Department scope applies to both reads and writes.

| Action | Worker | Supervisor | Manager | Executive |
| --- | --- | --- | --- | --- |
| View own work and start/complete it | Own assignments | Own assignments | Own assignments | Own assignments |
| View department work and assign it | No | Own department | Own department | No |
| Configure employees, departments, skills, shifts and machines | No | No | Authorised factory scope | No |
| Administer employee accounts | No | No | Authorised factory scope | No |
| Create enquiries and quotations | Sales department only | Sales department only | Sales department or authorised factory scope | Read only |
| Approve quotations | No | No | Authorised factory scope | Authorised factory scope |
| Receive material | Inventory department only | Inventory department only | Authorised factory scope | Read only |
| Generate and approve cutting proposals | No | Cutting department | Cutting department | Read only |
| Record dispatch | Dispatch department only | Dispatch department only | Authorised factory scope | Read only |
| View order cost summary | No | No | Authorised factory scope | Factory scope |

A role alone does not grant a department-specific operation; designated department membership or explicit factory-wide manager authority is required. Account provisioning and assignment of factory-wide authority must be protected, audited, and bootstrapped outside public self-registration. Access to other departments' commitments is limited to the minimum needed to report an unavailable shared resource. The current prototype uses database-backed accounts and hard-coded Cutting scope; this document is a target, not a claim that these controls exist.
