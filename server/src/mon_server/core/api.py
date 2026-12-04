"""Shared bases for the JSON DTOs of the driving adapters."""

from __future__ import annotations

from pydantic import BaseModel, ConfigDict
from pydantic.alias_generators import to_camel


class CamelModel(BaseModel):
    """camelCase on the wire, snake_case in Python. Responses may gain fields later, so their
    schemas do not forbid unknown ones (clients must ignore them)."""

    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, frozen=True)


class CamelRequest(CamelModel):
    """Requests reject unknown fields, so a client's typo is a 422 and not a silent default."""

    model_config = ConfigDict(extra="forbid")
