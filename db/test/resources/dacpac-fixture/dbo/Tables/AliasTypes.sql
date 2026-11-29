CREATE TABLE [dbo].[AliasTypes] (
    [Id]             INT           NOT NULL,
    [Cusip]          [dbo].[Cusip] NOT NULL,
    -- No explicit nullability: inherits NOT NULL from the alias type.
    [InheritedCusip] [dbo].[Cusip],
    [NullableCusip]  [dbo].[Cusip] NULL,
    -- sysname is a built-in alias of nvarchar(128).
    [SysNameCol]     SYSNAME       NOT NULL
);
