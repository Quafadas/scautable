CREATE TABLE [dbo].[StringTypes] (
    [CharCol]         CHAR (3)        NOT NULL,
    [VarCharCol]      VARCHAR (50)    NOT NULL,
    [VarCharMaxCol]   VARCHAR (MAX)   NOT NULL,
    [NCharCol]        NCHAR (3)       NOT NULL,
    [NVarCharCol]     NVARCHAR (50)   NOT NULL,
    [NVarCharMaxCol]  NVARCHAR (MAX)  NOT NULL,
    [TextCol]         TEXT            NOT NULL,
    [NTextCol]        NTEXT           NOT NULL
);
