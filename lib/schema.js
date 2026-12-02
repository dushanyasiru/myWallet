'use strict';

/**
 * One tab per table, named "db_<table>". Row 1 is the header. Column kinds:
 *   num = number, str = text, bool = boolean (default false), boolT = boolean (default true)
 * Rows are never removed: "deleted" is set to TRUE instead, so row numbers stay stable.
 */
const SCHEMA = {
  pots: [['id', 'num'], ['name', 'str'], ['sortOrder', 'num'], ['active', 'boolT'], ['defaultBudget', 'num'], ['deleted', 'bool']],
  pot_budgets: [['id', 'num'], ['potId', 'num'], ['month', 'str'], ['amount', 'num'], ['deleted', 'bool']],
  categories: [['id', 'num'], ['name', 'str'], ['sortOrder', 'num'], ['active', 'boolT'], ['deleted', 'bool']],
  expenses: [['id', 'num'], ['date', 'str'], ['description', 'str'], ['amount', 'num'], ['potId', 'num'], ['categoryId', 'num'], ['deleted', 'bool']],
  income: [['id', 'num'], ['date', 'str'], ['type', 'str'], ['source', 'str'], ['amount', 'num'], ['note', 'str'], ['deleted', 'bool']],
  bill_templates: [['id', 'num'], ['name', 'str'], ['defaultAmount', 'num'], ['active', 'boolT'], ['sortOrder', 'num'], ['deleted', 'bool']],
  bill_entries: [['id', 'num'], ['templateId', 'num'], ['name', 'str'], ['month', 'str'], ['amount', 'num'], ['status', 'str'], ['paidDate', 'str'], ['deleted', 'bool']],
  savings: [['id', 'num'], ['month', 'str'], ['amount', 'num'], ['note', 'str'], ['deleted', 'bool']],
  loans: [['id', 'num'], ['person', 'str'], ['direction', 'str'], ['amount', 'num'], ['date', 'str'], ['note', 'str'], ['status', 'str'], ['deleted', 'bool']],
  repayments: [['id', 'num'], ['loanId', 'num'], ['date', 'str'], ['amount', 'num'], ['note', 'str'], ['deleted', 'bool']],
  settings: [['id', 'num'], ['key', 'str'], ['value', 'str'], ['deleted', 'bool']],
  notifications: [['id', 'num'], ['type', 'str'], ['title', 'str'], ['body', 'str'], ['month', 'str'], ['createdAt', 'str'], ['readAt', 'str'], ['deleted', 'bool']],
};

const tab = (table) => `db_${table}`;
const colLetter = (n) => String.fromCharCode(64 + n); // up to 26 columns

const DEFAULTS = {
  pots: ['Commercial', 'Peoples', 'Extra'],
  categories: ['Transport', 'Groceries', 'Baby', 'Eating out & snacks', 'Family/gifts', 'Health', 'Home', 'Pet',
    'Personal & clothes', 'Outings', 'Business/promo', 'Other'],
  bills: ['Rent', 'Loan', 'SLT', 'Mobitel', 'Water', 'Electricity', 'Netflix', 'Apple', 'AI subscription',
    'Sofa instalment', 'Phone instalment'],
};

module.exports = { SCHEMA, DEFAULTS, tab, colLetter };
